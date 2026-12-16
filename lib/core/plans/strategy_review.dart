import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import '../chess/line_validator.dart';
import '../engine/engine_models.dart';
import '../features/position_delta.dart';
import '../features/position_feature_extractor.dart';
import '../search/move_facts.dart';
import '../search/why_not.dart';
import 'compass.dart';
import 'plan_comparer.dart';
import 'strategy_goal.dart';

String cpText(int value)=>value>=5000?'матовая разница':(value/100).toStringAsFixed(2).replaceAll('.',',');
String moveAt(ValidatedLine l,int i)=>'${SanFormatter.moveLabel(l.startFen,i)} ${l.san[i]}';
String _at(ValidatedLine l,int n)=>n==0?l.startFen:l.fens[n-1];
bool _white(String f)=>Setup.parseFen(f).turn==Side.white;
bool _finished(String fen)=>Chess.fromSetup(Setup.parseFen(fen)).isGameOver;

/// A choice preserves the actual line, the selected style and the starting
/// point of the branch. A shared fallback never masquerades as a new route.
class PlanChoice {
  PlanChoice(this.option,this.path,{this.route});
  factory PlanChoice.main(StrategyOption option)=>PlanChoice(option,option.path);
  final StrategyOption option;
  final PathResult path;
  final PlanRoute? route;
  Plan get plan=>option.plan;
  ValidatedLine get line=>path.line;
  int get pivot=>route?.pivot??0;
  String get title=>route?.goal??plan.title;
  String get label=>moveAt(line,pivot);
  String get risk=>route==null ? plan.risk.label : route!.evidence?.risk?.label??'Не определён';

  static String? unavailable(StrategyOption o,PlanRoute r,StrategyGoal g) {
    if(r.conditional) return 'Отдельное продолжение не найдено. Доступна общая линия.';
    if(g.future && r.pivot!>=g.latest!*2) return 'Развилка позже заданного срока.';
    if(g.limitCp!=null && o.path.cost+(r.cost??0)>g.limitCp!) return 'Превышает лимит потери оценки.';
    return null;
  }

  static Future<PlanChoice> select(Compass engine,StrategyOption o,PlanRoute r,StrategyGoal g) async {
    final reason=unavailable(o,r,g);
    if(reason!=null) throw FormatException(reason);
    final test=await engine.assess(r.line,g,o.path.cost+(r.cost??0),minPlies:r.pivot!+1);
    if(!test.main.exact && o.path.main.exact) throw FormatException('Продолжение нарушает условия. ${test.main.detail}');
    return PlanChoice(o,test,route:r);
  }
}

/// Keep analysis attached to one search result, also when the user
/// temporarily closes the strategy screen. A new search owns a new cache.
class PlanStudy {
  PlanStudy._(CompassResult result):choices=result.options.map(PlanChoice.main).toList();
  static final _studies=Expando<PlanStudy>();
  static PlanStudy of(CompassResult result)=>_studies[result]??=PlanStudy._(result);
  final List<PlanChoice> choices;
  final checks=<PlanChoice,Resilience>{};
  final orders=<PlanChoice,List<MoveOrder>>{};
  void replace(int index,PlanChoice choice) {
    final old=choices[index];
    if(old.option!=choice.option) throw const FormatException('Другой первый ход.');
    checks.remove(old);
    orders.remove(old);
    choices[index]=choice;
  }
}

enum Reaction {
  hold('Продолжать'), adapt('Изменить ход'), switchPlan('Пересмотреть план'),
  reserve('Запасной план'), unknown('Недостаточно данных'), end('Игра завершена');
  const Reaction(this.label);
  final String label;
}

class DefenceCheck {
  DefenceCheck(this.reply,this.styles,this.decision,this.detail,this.line,
      {this.original,this.gap,this.replyCost=0,this.difficulty=0});
  final String reply,detail;
  final List<String> styles;
  final Reaction decision;
  final ValidatedLine line;
  final ValidatedLine? original;
  final int? gap;
  final int replyCost,difficulty;
  bool get comparable=>decision!=Reaction.unknown && decision!=Reaction.end;
  bool get credible=>replyCost<=60;
  bool get held=>decision==Reaction.hold;
}

class Resilience {
  Resilience(this.checks);
  final List<DefenceCheck> checks;
  List<DefenceCheck> get sample=>checks.where((c)=>c.comparable && c.credible).toList();
  int get stable=>sample.where((c)=>c.held).length;
  String get ratio=>sample.isEmpty?'—':'$stable / ${sample.length}';
  int get difficulty {
    final all=sample.map((c)=>c.difficulty).where((d)=>d>0).toList();
    return all.isEmpty?0:(all.reduce((a,b)=>a+b)/all.length).round();
  }
  DefenceCheck? get warning=>sample.where((c)=>!c.held).firstOrNull;
}

class MoveOrder {
  MoveOrder(this.ply,this.title,this.detail,this.line,{this.other,this.swap,this.reversed});
  final int ply;
  final String title,detail;
  final ValidatedLine line;
  final ValidatedLine? other,reversed;
  final String? swap;
}

/// Local decisions are compared from the same FEN and side. Only our own
/// deviations consume the budget. Opponent mistakes are reported separately.
class StrategyReview {
  StrategyReview(this.engine,this.choice,this.goal);
  final Compass engine;
  final PlanChoice choice;
  final StrategyGoal goal;
  ValidatedLine get base=>choice.line;
  int get pivot=>choice.pivot;
  void check(){
    if(engine.lab.cancel.isCancelled) throw StateError('Проверка остановлена.');
  }
  ValidatedLine graft(int length,ValidatedLine tail,{ValidatedLine? onto}) {
    final root=onto??base;
    if(_at(root,length)!=tail.startFen || tail.truncated || tail.isEmpty) {
      throw const FormatException('Продолжение не соответствует позиции.');
    }
    final uci=[...root.uci.take(length),...tail.uci];
    final l=LineValidator.validate(startFen:root.startFen,maxPlies:uci.length,
        line:EngineLine(multipv:1,depth:tail.depth,score:tail.score,pvUci:uci));
    if(l.truncated) throw const FormatException('Ветка не прошла проверку ходов.');
    return l;
  }

  int loss(ValidatedLine a,ValidatedLine b)=>Compass.loss(a.score,b.score,_white(a.startFen));

  static List<String> styles(Position pos,MoveFacts f) {
    final b=pos.board;
    final next=f.to.rank+(pos.turn==Side.white?1:-1);
    final closed=f.role==Role.pawn && f.from.file==f.to.file && next>=0 && next<=7 &&
        b.piecesOf(pos.turn.opposite,Role.pawn).has(Square.fromCoords(f.to.file,Rank(next)));
    return [
      if(f.discovered || f.doubleCheck || f.forkTargets>=2 || f.skewer || f.sacrifice>=2) 'Тактика',
      if(f.check || f.centralBreak || f.stormPush || f.passedPush) 'Контригра',
      if(f.queenTrade || f.tradeOffer || f.captured!=null && f.captured!=Role.pawn) 'Взятие / размен',
      if(closed) 'Блокировка',
      if(f.castle || !f.check && f.captured==null && !f.centralBreak && !closed && !f.stormPush &&
         !f.passedPush && !f.tradeOffer && f.forkTargets<2) 'Тихий ход',
    ];
  }

  Future<Resilience> test() async {
    check();
    final f=base.fens[pivot];
    if(_finished(f)) return Resilience([]);
    engine.report('Ищу ответы на ${choice.label}');
    final pos=Chess.fromSetup(Setup.parseFen(f));
    final facts=MoveFactsAnalyzer.all(pos);
    final labels={for(final m in facts) m.uci:styles(pos,m)};
    final top=await engine.variations(f,count:4);
    final replies=<String,ValidatedLine>{for(final l in top.take(3)) engineUci(f,l.uci.first):l};
    final covered=<String>{for(final u in replies.keys) ...?labels[u]};
    // Probe the best legal representative of a missing response type.
    // Avoid including a weak reply merely to inflate the coverage ratio.
    for(final kind in ['Контригра','Блокировка','Взятие / размен','Тактика','Тихий ход']) {
      if(covered.contains(kind) || replies.length>=7) continue;
      final subset=facts.where((m)=>labels[m.uci]!.contains(kind)).map((m)=>m.uci).toList();
      if(subset.isEmpty) continue;
      engine.report('Проверяю ответ · $kind');
      final l=(await engine.restricted(f,subset)).first;
      final u=engineUci(f,l.uci.first);
      replies[u]=l;
      covered.addAll(labels[u]??const []);
    }
    final all=replies.values.toList()..sort((a,b)=>b.score.pov(white:_white(f)).sortValue.compareTo(a.score.pov(white:_white(f)).sortValue));
    final out=<DefenceCheck>[];
    for(final (i,reply) in all.indexed) {
      check();
      engine.report('Ответ ${i+1} из ${all.length} · ${reply.san.first}');
      final tags=[if(i==0)'Лучший ответ',...?labels[engineUci(f,reply.uci.first)]];
      out.add(await evaluate(reply,tags,loss(all.first,reply)));
    }
    check();
    return Resilience(out);
  }

  Future<ValidatedLine?> _force(String f,String uci,List<ValidatedLine> choices) async {
    if(_finished(f)) return null;
    final m=Move.parse(uci);
    if(m==null || !Chess.fromSetup(Setup.parseFen(f)).isLegal(m)) return null;
    final u=engineUci(f,uci);
    return choices.where((l)=>engineUci(f,l.uci.first)==u).firstOrNull ??
        (await engine.variations(f,move:u)).first;
  }

  Future<PathResult> _fit(ValidatedLine line,int spent,int min) async {
    if(goal.future && min>goal.latest!*2) {
      final n=goal.latest!*2;
      final snap=LineValidator.validate(startFen:line.startFen,maxPlies:n,
          line:EngineLine(multipv:1,depth:line.depth,score:line.score,pvUci:line.uci));
      return PathResult(line,goal.evaluate(snap,cost:spent),null,spent);
    }
    return engine.assess(line,goal,spent,minPlies:min);
  }

  Future<DefenceCheck> evaluate(ValidatedLine response,List<String> styles,int replyCost) async {
    check();
    final seed=graft(pivot+1,response);
    final n=pivot+2;
    final pos=seed.fens[n-1];
    final name=moveAt(seed,n-1);
    final own=await engine.variations(pos,count:4);
    final decision=Decision.measure(pos,own);
    DefenceCheck result(Reaction status,String text,ValidatedLine line,{ValidatedLine? original,int? gap}) =>
        DefenceCheck(name,styles,status,text,line,original:original,gap:gap,replyCost:replyCost,difficulty:decision.difficulty);
    if(own.isEmpty) return result(Reaction.end,'После $name нет легального продолжения.',seed);
    if(base.uci.length<=n && !goal.hasGoal) {
      return result(Reaction.unknown,'В исходной ветке не было следующего хода для проверки.',graft(n,own.first,onto:seed));
    }
    final old=base.uci.length>n?await _force(pos,base.uci[n],own):null;
    final gap=old==null?null:loss(own.first,old);
    final intention=base.san.length>n?moveAt(base,n):null;
    final original=old==null?null:graft(n,old,onto:seed);
    // Identical coordinates can represent a very different decision:
    // a recapture may now be a quiet move, or the check may have disappeared.
    var changed='';
    if(old!=null) {
      final dest=(Move.parse(base.uci[n])! as NormalMove).to;
      final was=Setup.parseFen(_at(base,n)).board.roleAt(dest);
      final now=Setup.parseFen(pos).board.roleAt(dest);
      if(base.san[n].contains('x') && (!old.san.first.contains('x') || was!=now)) {
        changed='На ${dest.name} больше нет прежней цели для взятия.';
      } else if(base.san[n].endsWith('#') && !old.san.first.endsWith('#')) {
        changed='Ход ${old.san.first} уже не ставит мат.';
      } else if(base.san[n].endsWith('+') && !old.san.first.endsWith('+') && !old.san.first.endsWith('#')) {
        changed='Ход ${old.san.first} больше не даёт шах.';
      }
    }
    final explanation=intention==null ? 'Проверяю цель к заданному сроку.' :
        old==null?'$intention теперь невозможен.':
        gap!>35?'$intention уступает ${own.first.san.first} на ${cpText(gap)}.':
        'Можно сохранить $intention. Потеря · ${cpText(gap)}.';
    PathResult? reserve, adjusted;
    final checked=<String>{};
    String missed='';
    for(final l in [if(old!=null) old,...own]) {
      if(!checked.add(l.uci.first)) continue;
      final extra=loss(own.first,l);
      if(extra>35 || extra+choice.path.cost>(goal.limitCp??100000)) continue;
      final path=await _fit(graft(n,l,onto:seed),choice.path.cost+extra,n+1);
      if(path.main.exact) {
        if(l==old && changed.isEmpty || intention==null) {
          return result(Reaction.hold,'$explanation ${path.main.detail}'.trim(),path.line,gap:gap);
        }
        adjusted??=path;
      } else {
        if(missed.isEmpty) missed=path.main.detail;
        if(path.backup?.exact==true) reserve??=path;
      }
    }
    final alt=adjusted??reserve;
    final chosen=alt?.line??graft(n,own.first,onto:seed);
    final action=moveAt(chosen,n);
    final status=adjusted!=null ? (goal.hasGoal?Reaction.adapt:Reaction.switchPlan) :
        reserve!=null?Reaction.reserve:Reaction.switchPlan;
    final reason=changed.isNotEmpty?changed:old!=null && gap!<=35 ? 'Ход $intention не сохраняет условия.' : explanation;
    final detail=adjusted!=null ? (goal.hasGoal?'Цель сохраняется после $action.':'Вместо этого проверьте $action.') :
        reserve!=null?'После $action срабатывает запасной план.':
        'В проверенных ответах цель не подтверждена. Лучший ход · $action. $missed';
    final same=original!=null && chosen.uci.length>n && original.uci[n]==chosen.uci[n];
    return result(status,'$reason $detail',chosen,original:same?null:original,gap:gap);
  }

  Future<List<MoveOrder>> order() async {
    check();
    final list=<MoveOrder>[];
    for(var i=pivot;i<base.uci.length && list.length<3;i+=2) {
      final fen=_at(base,i);
      engine.report('Проверяю порядок · ${moveAt(base,i)}');
      final options=await engine.variations(fen,count:4);
      final current=await _force(fen,base.uci[i],options);
      if(current==null || options.isEmpty) throw const FormatException('Не удалось воспроизвести ход.');
      final cost=loss(options.first,current);
      final rivals=options.where((l)=>engineUci(fen,l.uci.first)!=engineUci(fen,current.uci.first)).toList();
      final other=rivals.firstOrNull;
      final legal=MoveFactsAnalyzer.legalMoves(Chess.fromSetup(Setup.parseFen(fen))).length;
      final gap=other==null?0:loss(current,other);
      final title=legal==1?'Единственный легальный ход':cost>35?'Стоит заменить':
          other==null?'Мало данных':gap>80?'Точность критична':gap>35?'Важен момент':'Есть альтернатива';
      final detail=legal==1?'Правила не оставляют выбора.':cost>35?
          'В новом расчёте ${current.san.first} уступает ${options.first.san.first} на ${cpText(cost)}.':
          other==null?'Рассчитан только один ход.':
          'Проверено ходов · ${options.length} из $legal. ${other.san.first} '+
          (cost>0?'сильнее на ${cpText(cost)}.':gap==0?'равноценно по оценке.':'уступает на ${cpText(gap)}.');
      final swap=i+2<base.san.length ? await reverse(i,options) : null;
      list.add(MoveOrder(i,title,detail,graft(i,current),other:other==null?null:graft(i,other),
          swap:swap?.$1,reversed:swap?.$2));
    }
    check();
    return list;
  }

  /// Play the later move now, let Stockfish choose a fresh response,
  /// then force the delayed move. Do not reuse the previous reply.
  Future<(String,ValidatedLine?)> reverse(int i,List<ValidatedLine> choices) async {
    check();
    final f=_at(base,i);
    final later=base.uci[i+2];
    final m=Move.parse(later)! as NormalMove;
    final a=base.san[i], b=base.san[i+2];
    final title='$b до $a';
    if(Setup.parseFen(f).board.pieceAt(m.from)!=Setup.parseFen(_at(base,i+2)).board.pieceAt(m.from)) {
      return ('$title невозможно. Сначала фигура должна попасть на ${m.from.name}.',null);
    }
    final early=await _force(f,later,choices);
    if(early==null) return ('$title невозможно по правилам.',null);
    final first=graft(i,early);
    final responses=await engine.variations(early.fens.first,count:3);
    if(responses.isEmpty) return ('После ${early.san.first} партия завершена.',first);
    final best=responses.first;
    final two=graft(i+1,best,onto:first);
    final at=best.fens.first;
    final own=await engine.variations(at,count:4);
    final delayed=await _force(at,base.uci[i],own);
    final header='${early.san.first} ${best.san.first}';
    if(delayed==null || own.isEmpty) return ('После $header уже нельзя сыграть $a.',two);
    final line=graft(i+2,delayed,onto:two);
    final firstLoss=loss(choices.first,early), secondLoss=loss(own.first,delayed);
    final spent=(i==0?0:choice.path.cost)+firstLoss+secondLoss;
    final path=await _fit(line,spent,i+3);
    check();
    final same=base.fens[i+2].split(' ').take(4).join(' ')==line.fens[i+2].split(' ').take(4).join(' ');
    final status=!path.main.exact?'Условия нарушены. ${path.main.detail}':
        firstLoss+secondLoss>35?'Перестановка рискованна.':
        same?'Перестановка приводит к той же позиции.':'Порядок можно изменить в проверенной линии. Позиция будет другой.';
    return ('$status $header ${delayed.san.first}. Потери в двух решениях · ${cpText(firstLoss)} и ${cpText(secondLoss)}.',path.line);
  }
}

/// Compare legal snapshots at a shared ply. The evaluation shown separately
/// belongs to the root choice, not to the intermediate board.
class PlanDuel {
  PlanDuel(this.a,this.b) {
    if(a.line.startFen!=b.line.startFen) throw const FormatException('Нужна общая исходная позиция.');
  }
  final PlanChoice a,b;
  int get limit=>math.min(a.line.san.length,b.line.san.length);
  int get split {
    for(var i=0;i<limit;i++) {
      if(engineUci(_at(a.line,i),a.line.uci[i])!=engineUci(_at(b.line,i),b.line.uci[i])) return i+1;
    }
    return 0;
  }
  String get contrast {
    final x=a.plan.line.score, y=b.plan.line.score;
    if(x.isMate || y.isMate) return 'Матовые оценки нужно сравнивать по стороне и расстоянию до мата.';
    final diff=(x.cp!-y.cp!)*(_white(a.line.startFen)?1:-1);
    if(diff.abs()<=20) return 'Оценки первых ходов близки. Сравните сложность и контригру.';
    return 'Для стороны хода первый ход плана ${diff>0?"А":"Б"} сильнее на ${cpText(diff.abs())} пешки.';
  }

  List<(String,String,String)> rows(int ply,Resilience? left,Resilience? right) {
    final n=ply.clamp(0,limit);
    final own=Setup.parseFen(a.line.startFen).turn;
    String number(int d)=>d==0?'—':'$d / 10';
    String material(Board b)=>_balance(b,own);
    final x=Setup.parseFen(_at(a.line,n)).board,y=Setup.parseFen(_at(b.line,n)).board;
    String center(Board b)=>'${['d4','e4','d5','e5'].where((s)=>b.attacksTo(Square.parse(s)!,own).isNotEmpty).length} / 4';
    return [
      ('Первый ход',a.plan.firstMove,b.plan.firstMove),
      ('Оценка за белых',a.plan.line.score.format(),b.plan.line.score.format()),
      ('Риск на входе',a.plan.risk.label,b.plan.risk.label),
      ('Риск продолжения',a.route==null?'—':a.risk,b.route==null?'—':b.risk),
      ('Сложность игры',number(a.option.myDifficulty),number(b.option.myDifficulty)),
      ('Давление',number(a.option.pressure),number(b.option.pressure)),
      ('План сохранён',left?.ratio??'—',right?.ratio??'—'),
      ('Материал за вас',material(x),material(y)),
      ('Контроль центра',center(x),center(y)),
      ('Прикрытие короля','${PositionDelta.shield(x,own)} / 3','${PositionDelta.shield(y,own)} / 3'),
      ('Проходные','${PawnSnapshot.of(x,own).passed.length}','${PawnSnapshot.of(y,own).passed.length}'),
    ];
  }
  String _balance(Board b,Side s) {
    final n=PositionFeatureExtractor.sideMaterial(b,s)-PositionFeatureExtractor.sideMaterial(b,s.opposite);
    return n>0?'+$n':'$n';
  }
}
