import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import '../chess/line_validator.dart';
import '../engine/engine_models.dart';
import '../features/board_ideas.dart';
import '../features/motifs.dart';
import '../features/position_feature_extractor.dart';
import '../matching/query_intents.dart';
import '../search/candidate_selector.dart';
import '../search/move_facts.dart';
import 'plan_comparer.dart';
import 'strategy_goal.dart';
import 'strategy_lab.dart';

/// Difficulty of finding a move, not the objective evaluation. An only
/// legal move is trivial. A quiet only-good move among many is not.
class Decision {
  const Decision(this.san,this.legal,this.examined,this.good,this.gap,this.difficulty);
  final String san;
  final int legal, examined, good, gap, difficulty;
  factory Decision.measure(String fen,List<ValidatedLine> choices) {
    final pos=Chess.fromSetup(Setup.parseFen(fen));
    final n=MoveFactsAnalyzer.legalMoves(pos).length;
    if(choices.isEmpty) return Decision('',n,0,0,0,0);
    int score(ValidatedLine l)=>l.score.pov(white:pos.turn==Side.white).sortValue;
    final sorted=[...choices]..sort((a,b)=>score(b)-score(a));
    final top=sorted.first, move=top.san.first;
    final gap=sorted.length>1 ? score(top)-score(sorted[1]) : 0;
    final good=sorted.where((l)=>score(top)-score(l)<=40 && top.score.isMate==l.score.isMate).length;
    final obvious=move.contains('x') || move.endsWith('+') || move.endsWith('#');
    final d=n<=1 ? 1 : sorted.length==1 ? 0 : (2+(n>=20?2:1)+(good==1?3:good==2?1:0)+
        (gap>=100?2:0)+(obvious ? -2:1)).clamp(1,10);
    return Decision(move,n,choices.length,good,gap,d);
  }
  String get explain {
    if(examined==0) return 'Нет продолжения.';
    if(legal==1) return '$san — единственный легальный ход.';
    if(examined==1) return 'Для сравнения нужна ещё одна линия.';
    return '$san · из $examined проверенных ходов $good в пределах 0,40 пешки. '
        '${gap>=5000 ? 'Есть разница в матовых оценках.' : 'Разрыв с ближайшим ходом · ${(gap/100).toStringAsFixed(2)}.'}';
  }
}

class PathResult {
  const PathResult(this.line,this.main,this.backup,this.cost);
  final ValidatedLine line;
  final GoalFit main;
  final GoalFit? backup;
  final int cost;
  bool get rescued=>!main.exact && backup?.exact==true;
  String get status=>main.exact?'Цель достигнута':rescued?'Сработал запасной план':'Частичное совпадение';
  int get value=>(main.exact?3000:rescued?1500:0)+main.value-cost.clamp(0,1000);
}

class ReplyNode {
  ReplyNode(this.answer,this.path,this.own,this.following,this.index);
  final int index;
  final CounterPlan answer;
  final PathResult path;
  final Decision own, following;
  final children=<ReplyNode>[];
  PathResult? reserveLine;
  String get condition {
    final l=path.line;
    return 'Если ${answer.line.san.first}${l.san.length>index+1 ? ', то ${l.san[index+1]}' : ''}';
  }
}

class StrategyOption {
  StrategyOption(this.plan,this.cost,this.resources,this.path);
  Plan plan;
  final int cost;
  final List<String> resources;
  PathResult path;
  Decision? opponent;
  final replies=<ReplyNode>[];
  int get myDifficulty => _average(replies.map((r)=>r.own));
  int get defenceDifficulty => _average([?opponent, ...replies.map((r)=>r.following)]);
  int _average(Iterable<Decision> ds) {
    final list=ds.where((d)=>d.difficulty!=0).toList();
    return list.isEmpty ? 0 : (list.fold<int>(0,(n,d)=>n+d.difficulty)/list.length).round();
  }
  int get direct => replies.where((r) => r.path.main.exact).length;
  int get withFallback => replies.where((r) => !r.path.main.exact &&
      (r.path.rescued || r.reserveLine?.backup?.exact == true)).length;
  int get covered => direct + withFallback;
  bool meets(StrategyGoal g) => path.main.exact &&
      (g.fallback.isEmpty || hasReserve) && (!g.resources || resources.isNotEmpty) &&
      (g.style == null || plan.risk == g.style);
  String get coverage => replies.isEmpty ? 'Ответы не проверены' :
      'Основная цель · $direct из ${replies.length} ответов'
      '${withFallback > 0 ? "   Запасной план · $withFallback" : ""}';
  bool get hasReserve=>path.backup?.exact==true || replies.any((n)=>n.reserveLine!=null || n.path.backup?.exact==true);
  int get pressure {
    final first=opponent;
    if(first==null || first.examined<2) return 0;
    final repeated=replies.where((r)=>r.following.good==1 && r.following.examined>=2).length;
    final threats=resources.any((r)=>r.contains('вилка')||r.contains('двойн')||r.contains('перегруз'));
    return (defenceDifficulty+(repeated>0?1:0)+(threats?1:0)).clamp(1,10);
  }
  int score(StrategyGoal g,PlanRisk? style) {
    final fit=path.main;
    final styleBonus=style==plan.risk && path.cost<=35 ? (g.style == null ? 16 : 60) : 0;
    // Do not reward an option just for having more replies available.
    final resilience = replies.isEmpty ? 0 :
        ((direct*50 + withFallback*20)/replies.length).round();
    return (fit.exact?10000:0)+(path.rescued?2000:0)+(g.fallback.isNotEmpty && hasReserve ? 600:0)+fit.value+
        (g.hasGoal ? resilience:0)+(g.pressure?pressure*11:0)-
        (g.easy?(myDifficulty==0 ? 6:myDifficulty)*10:0)+
        (g.resources && resources.isNotEmpty?300:0)+styleBonus-path.cost.clamp(0,10000);
  }
}

class CompassResult {
  const CompassResult(this.goal,this.options,this.examined,this.diagnosis);
  final StrategyGoal goal;
  final List<StrategyOption> options;
  final int examined;
  final String diagnosis;
  bool get confirmed=>options.any((o)=>o.meets(goal));
}

/// One engine pipeline for the catalogue, future-position search, practical
/// comparison and a decision tree. Every node has its own side-to-move.
class Compass {
  Compass(this.lab,this.report);
  final StrategyLab lab;
  final void Function(String) report;
  final _memo=<String,List<ValidatedLine>>{};
  static const extractor=PositionFeatureExtractor();
  void _guard() {
    if(lab.cancel.isCancelled) throw StateError('Расчёт остановлен.');
  }

  Future<List<ValidatedLine>> _search(String fen,int pv,int depth,{List<String> restrict=const []}) async {
    _guard();
    final key='$fen:$pv:$depth:${restrict.join(',')}';
    if(_memo[key] case final cached?) return cached;
    if(Chess.fromSetup(Setup.parseFen(fen)).isGameOver) return [];
    final cfg=lab.config.copyWith(multiPv:pv,depth:math.min(depth,lab.config.depth??depth),searchMoves:restrict);
    final r=await lab.analyse(fen,cfg,cancel:lab.cancel);
    _guard();
    if(r.fen!=fen || r.cancelled) throw StateError('Движок не закончил расчёт.');
    final lines=LineValidator.validateAll(startFen:fen,lines:r.lines,maxPlies:30)
        .where((l)=>!l.truncated && (restrict.isEmpty || restrict.contains(l.uci.first))).toList();
    int v(ValidatedLine l)=>l.score.pov(white:Setup.parseFen(fen).turn==Side.white).sortValue;
    lines.sort((a,b)=>v(b)-v(a));
    if(lines.isEmpty) throw StateError('Не получено легальных продолжений.');
    return _memo[key]=lines;
  }

  /// Shared validated MultiPV search for the interactive analysis board.
  Future<List<ValidatedLine>> variations(String fen, {int count=3, String? move}) =>
      _search(fen, move==null ? count : 1, 15, restrict:move==null ? const [] : [move]);

  Future<List<ValidatedLine>> restricted(String fen,List<String> moves) {
    if(moves.isEmpty) throw const FormatException('Нет ходов для проверки.');
    return _search(fen,1,15,restrict:moves);
  }

  static int loss(EngineScore best,EngineScore score,bool white) {
    final a=best.pov(white:white), b=score.pov(white:white);
    if(a.isMate && b.isMate && a.sortValue.sign==b.sortValue.sign) return 0;
    return math.max(0,a.sortValue-b.sortValue);
  }

  static ValidatedLine _replay(String fen,List<String> moves,ValidatedLine score) {
    final l=LineValidator.validate(startFen:fen,maxPlies:moves.length,
        line:EngineLine(multipv:1,depth:score.depth,score:score.score,pvUci:moves));
    if(l.truncated || l.isEmpty) throw const FormatException('Отклонена нелегальная ветка.');
    return l;
  }

  static List<String> resources(ValidatedLine line,Set<String> initial) {
    final p=extractor.extract(line);
    final seen=Motifs.inLine(p).difference(initial);
    const special={'overload','domination','king_net','deficit','second_front','base_target','queen_trapped',
      'triple','alekhine','knight_v_bad','enemy_iso','double_pressure','rook_pressure','dynamic','positional_sac',
      'double_tempo','block_line','free_bishop','king_discover','knight_post','open_diag','fork','pin','skewer',
      'discovered_attack','double_check','zwischenzug','deflection','clearance','remove_guard','battery',
      'minority_attack','cutoff','protected_passer','passer_push','seventh','outside_passer','rook_lift'};
    final result=<String>{};
    for(final m in p.tactics.markers) {
      if(m.byWhite!=p.moverWhite || m.ply==null || !special.contains(m.type)) continue;
      final name=Intents.labels[m.type]??BoardIdeas.labels[m.type];
      if(name!=null) result.add('${line.san[m.ply!]} · $name');
    }
    for(final id in seen.where(special.contains)) { result.add(Motifs.labels[id]!); }
    if([...p.material.sacrifices,...p.material.unsoundSacrifices].any((s)=>s.byWhite==p.moverWhite)) {
      result.add('возможная жертва материала');
    }
    if(p.moverWhite ? p.kingBlack.mated : p.kingWhite.mated) result.add('матовая атака');
    final f=Chess.fromSetup(Setup.parseFen(line.startFen));
    final first=MoveFactsAnalyzer.of(f,Move.parse(line.uci.first)! as NormalMove);
    if(first.centralBreak) result.add('пешечный подрыв в центре');
    return result.take(5).toList();
  }

  /// Truncate to a common horizon before measuring. A match at an
  /// earlier or later moment cannot substitute for the requested interval.
  Future<PathResult> assess(ValidatedLine line,StrategyGoal g,int cost,{int minPlies=0}) async {
    var full=line;
    final end=(g.latest??0)*2;
    final visited=<String>{};
    while(full.uci.length<end) {
      final key=full.endFen.split(' ').take(4).join(' ');
      if(!visited.add(key)) break;
      final r=await _search(full.endFen,1,11);
      if(r.isEmpty) break;
      full=_replay(line.startFen,[...full.uci,...r.first.uci],line);
    }
    PathResult? best;
    final length=full.uci.length;
    final last=g.future ? math.min(length,end):length;
    if(minPlies>last) throw const FormatException('Ветка выходит за заданный срок.');
    final start=g.future ? math.min(length,math.max(minPlies+minPlies%2,g.earliest!*2)):length;
    for(var n=start;n<=last;n+=2) {
      final slice=n==length ? full:_replay(line.startFen,full.uci.take(n).toList(),line);
      final fit=g.evaluate(slice,cost:cost);
      final backup=g.fallback.isEmpty?null:g.evaluate(slice,cost:cost,reserve:true);
      final test=PathResult(slice,fit,backup,cost);
      if(best==null || test.value>best.value) best=test;
    }
    return best!;
  }

  /// Probe an alternative at the first missed checkpoint, with best
  /// defence. Additional costs are relative to the choice at that node.
  Future<PathResult> _improve(PathResult best,StrategyGoal g,{int minPrefix=2}) async {
    if(best.main.exact || !g.hasGoal || best.line.uci.length<=minPrefix) return best;
    final seed=best.line;
    final checkpoint=g.future ? (g.earliest!-1)*2 : minPrefix;
    final pivots={minPrefix,checkpoint}.where((n)=>n>=minPrefix && n<seed.uci.length);
    final initial=best.cost;
    for(final n in pivots) {
      final at=seed.fens[n-1];
      final own=await _search(at,4,12);
      for(final option in own) {
        final cost=initial+loss(own.first.score,option.score,Setup.parseFen(at).turn==Side.white);
        if(cost>(g.limitCp??100)) continue;
        final l=_replay(seed.startFen,[...seed.uci.take(n),...option.uci],option);
        final candidate=await assess(l,g,cost,minPlies:n+1);
        if(candidate.value>best.value) best=candidate;
      }
    }
    return best;
  }

  /// First ply is ours, second is the opponent's choice. Keep the
  /// adversary's best answer first even if another answer fits better.
  Future<List<ReplyNode>> branches(ValidatedLine prefix,StrategyGoal g,int cost,{int count=3}) async {
    if(prefix.uci.length.isEven) throw const FormatException('Нужен ход игрока перед ответом.');
    final theirs=await _search(prefix.endFen,4,13);
    final nodes=<ReplyNode>[];
    for(final response in theirs.take(count)) {
      final merged=_replay(prefix.startFen,[...prefix.uci,...response.uci],response);
      final base=prefix.uci.length+1;
      final myChoices=await _search(response.fens.first,4,12);
      var chosen=await assess(merged,g,cost,minPlies:base);
      if(!chosen.main.exact && (g.hasGoal || g.fallback.isNotEmpty)) {
        chosen=await _improve(chosen,g,minPrefix:base);
      }
      final next=chosen.line.uci.length>base ?
          await _search(chosen.line.fens[base],3,11):<ValidatedLine>[];
      final node=ReplyNode(CounterPlan(response),chosen,
          Decision.measure(response.fens.first,myChoices),
          next.isEmpty?const Decision('',0,0,0,0,0):Decision.measure(chosen.line.fens[base],next),base-1);
      // A fallback can be a different decision in the same position.
      // Test it after the same reply, carrying over the original exclusions.
      if(g.fallback.isNotEmpty && chosen.backup?.exact!=true && chosen.line.uci.length>base) {
        for(final alt in myChoices) {
          if(alt.uci.first==chosen.line.uci[base]) continue;
          final extra=loss(myChoices.first.score,alt.score,Setup.parseFen(response.fens.first).turn==Side.white);
          if(cost+extra>(g.limitCp??100)) continue;
          final trial=await assess(_replay(prefix.startFen,[...merged.uci.take(base),...alt.uci],alt),g,cost+extra,minPlies:base+1);
          if(trial.backup?.exact==true) {
            node.reserveLine=trial;
            break;
          }
        }
      }
      nodes.add(node);
    }
    return nodes;
  }

  Future<List<ReplyNode>> expand(ReplyNode node,StrategyGoal g) {
    final line=node.path.line;
    final ply=node.index;
    final n=ply+2;
    if(ply==0 || n>line.uci.length || (g.future && n>g.latest!*2)) throw const FormatException('Ветка завершена.');
    return branches(_replay(line.startFen,line.uci.take(n).toList(),line),g,node.path.cost);
  }

  Future<CompassResult> run(String fen,StrategyGoal g,{PlanRisk? preference}) async {
    report('Сравниваю первые ходы');
    final pos=Chess.fromSetup(Setup.parseFen(fen));
    final base=await _search(fen,5,15);
    if(base.isEmpty) throw const FormatException('Игра завершена.');
    final white=pos.turn==Side.white;
    final initial=Motifs.read(pos,pos.turn);
    final options=MoveFactsAnalyzer.all(pos);
    final ranked=<String,double>{};
    for(final fact in options) {
      var score=CandidateSelector.score(g.requiredIdeas,fact);
      for(final (r,s) in g.squares) {
        if(fact.role!=r) continue;
        score+=fact.to==s?3:(Motifs.distance(fact.from,s)-Motifs.distance(fact.to,s))*.1;
      }
      if(g.resources || g.pressure || !g.hasGoal) {
        score+=(fact.pinCreated || fact.discovered || fact.forkTargets>=2 || fact.skewer ? 2:0)+
            (fact.centralBreak || fact.newPassed || fact.sacrifice>0 && fact.kingZoneHits>0 ? .8:0)+
            fact.kingZoneHits*.12;
        score+=fact.motifs.difference(initial).intersection({'king_net','overload','double_pressure','second_front','domination'}).length;
      }
      if(score>0 && !base.any((l)=>l.uci.first==fact.uci)) ranked[fact.uci]=score;
    }
    final order=ranked.keys.toList()..sort((a,b)=>ranked[b]!.compareTo(ranked[a]!));
    final restrict=order.take(5).toList();
    final all=[...base,if(restrict.isNotEmpty) ...await _search(fen,restrict.length,15,restrict:restrict)];
    final choices=<StrategyOption>[];
    final top=all.map((l)=>l.score).reduce((a,b)=>a.pov(white:white).sortValue>b.pov(white:white).sortValue?a:b);
    for(final (i,l) in all.indexed) {
      report('Проверяю цели · ${i+1} из ${all.length}');
      final cost=loss(top,l.score,white);
      if(cost>(g.limitCp??120)) continue;
      final test=await assess(l,g,cost);
      final p=extractor.extract(test.line,bestScore:top);
      final plans=PlanComparer.plans(fen,[test.line],[p],initialLoss:cost);
      final resourcesFound=resources(test.line,initial);
      choices.add(StrategyOption(plans.first,cost,resourcesFound,test));
    }
    final style=g.style??preference;
    int orderBy(StrategyOption a,StrategyOption b)=>b.score(g,style).compareTo(a.score(g,style));
    choices.sort(orderBy);
    // Retain the strongest match. Prefer distinct strategic purposes
    // inside a narrow score band, never dropping explicit goal matches.
    final finalists=<StrategyOption>[];
    final remaining=[...choices];
    while(finalists.length<4 && remaining.isNotEmpty) {
      final leader=remaining.first;
      final pick=remaining.where((o)=>o.path.main.exact==leader.path.main.exact &&
          o.meets(g)==leader.meets(g) && o.cost<=math.max(35,leader.cost) &&
          o.score(g,style)>=leader.score(g,style)-35 &&
          !finalists.any((p)=>p.plan.kind==o.plan.kind)).firstOrNull ?? leader;
      finalists.add(pick);
      remaining.remove(pick);
    }
    final brancher=PlanComparer(analyse:lab.analyse,config:lab.config);
    for(final (i,o) in finalists.indexed) {
      report('Считаю ответы · ${i+1} из ${finalists.length}');
      final first=_replay(fen,[o.path.line.uci.first],o.path.line);
      final responses=await _search(first.endFen,4,13);
      o.opponent=Decision.measure(first.endFen,responses);
      o.replies.addAll(await branches(first,g,o.cost));
      if(o.replies.isNotEmpty) {
        o.path=o.replies.first.path;
        o.resources..clear()..addAll(resources(o.path.line,initial));
      }
      final updated=o.path.line.copyWith(score:o.plan.line.score);
      final classified=PlanComparer.plans(fen,[updated],[extractor.extract(updated,bestScore:top)],initialLoss:o.path.cost).first;
      o.plan=await brancher.withBranches(classified,lab.cancel,deadline:g.latest);
    }
    _guard();
    finalists.sort((a,b) {
      // Prefer exact matches, but never reward a dangerous downgrade just
      // for matching a style when the user gave no explicit loss budget.
      bool suitable(StrategyOption o) => o.meets(g) && o.path.cost <= (g.limitCp ?? 35);
      if (suitable(a) != suitable(b)) {
        return suitable(a) ? -1 : 1;
      }
      return orderBy(a,b);
    });
    final diagnosis=PlanComparison(fen:fen,plans:finalists.map((o)=>o.plan).toList()).diagnosis;
    return CompassResult(g,finalists,all.length,diagnosis);
  }
}
