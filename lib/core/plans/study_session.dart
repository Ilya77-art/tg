import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import '../chess/line_validator.dart';
import '../engine/engine_models.dart';
import '../features/position_delta.dart';
import '../search/why_not.dart';
import 'compass.dart';
import 'plan_comparer.dart';
import 'position_lens.dart';
import 'strategy_goal.dart';
import 'strategy_lab.dart';

/// Both snapshots come from the same legal path. All metrics are for the
/// two actual boards, never the evaluation of a different engine node.
class BoardComparison {
  BoardComparison(this.before, this.after) : delta = PositionDelta.compute(before, after);
  final String before, after;
  final PositionDelta delta;
  static String balance(int n) => n > 0 ? '+$n' : '$n';
  static String _centre(String fen) {
    final b = Setup.parseFen(fen).board;
    int count(Side side) => ['d4','e4','d5','e5']
        .where((s)=>b.attacksTo(Square.parse(s)!,side).isNotEmpty).length;
    return '${count(Side.white)} / ${count(Side.black)}';
  }

  List<(String,String,String)> get rows => [
    ('Материал за белых',balance(delta.materialBefore),balance(delta.materialAfter)),
    ('Контроль центра',_centre(before),_centre(after)),
    ('Прикрытие короля','${delta.white.shieldBefore} / ${delta.black.shieldBefore}',
        '${delta.white.shieldAfter} / ${delta.black.shieldAfter}'),
    ('Проходные','${delta.white.before.passed.length} / ${delta.black.before.passed.length}',
        '${delta.white.after.passed.length} / ${delta.black.after.passed.length}'),
    ('Изолированные пешки','${delta.white.before.isolated.length} / ${delta.black.before.isolated.length}',
        '${delta.white.after.isolated.length} / ${delta.black.after.isolated.length}'),
  ];
  String get summary {
    final sentences = DeltaNarrator.sentences(delta);
    if (before == after) return 'Выбрана одна и та же позиция.';
    final centre = rows[1];
    if (centre.$2 != centre.$3) {
      sentences.add('Поля центра под контролем белых и чёрных · ${centre.$2} → ${centre.$3}.');
    }
    if (sentences.isEmpty) return 'Баланс материала и основные признаки структуры не изменились.';
    return sentences.take(4).join(' ');
  }
}

class ReplyStudy {
  const ReplyStudy(this.reply,this.full,this.choice,this.continuity,this.fit);
  final CounterPlan reply;
  final ValidatedLine full;
  final Decision? choice;
  final String continuity;
  final String fit;
  String get summary => [
    reply.goal, reply.defence, if (continuity.isNotEmpty) continuity,
    if (fit.isNotEmpty) fit,
  ].join(' ');
}

typedef _Frame = ({ValidatedLine line, int ply, int anchor, int pin, StrategyGoal goal,
  String? advice, int cost, List<ReplyStudy> replies});

/// A session is scoped to the position the player opened. A fork keeps
/// the entire prefix and the user's colour, even when Black moved first.
class StudySession {
  StudySession(this.line, {StrategyGoal? request, int start=0, this.cost=0})
      : goal=request ?? StrategyGoal.parse(''), root=line.startFen {
    if (line.truncated || line.isEmpty) throw const FormatException('Нет проверенной линии.');
    ply = start > 0 ? math.min(start,line.san.length) : math.min(6,line.san.length);
  }

  final String root;
  ValidatedLine line;
  StrategyGoal goal;
  int cost;
  int ply=0, pin=0, anchor=0;
  String? advice;
  final history=<(String,String)>[];
  final _undo=<_Frame>[];
  List<ReplyStudy> replies=const [];
  bool get canUndo=>_undo.isNotEmpty;
  String fenAt(int n)=> n==0 ? root : line.fens[n-1];
  String label(int n)=>n==0 ? 'Начало' : '${SanFormatter.moveLabel(root,n-1)} ${line.san[n-1]}';
  ValidatedLine? _seen;
  Plan? _idea;
  Plan get idea {
    if(!identical(line,_seen)) {
      _idea=CounterPlan(line).idea;
      _seen=line;
    }
    return _idea!;
  }
  BoardComparison get comparison => BoardComparison(fenAt(pin),fenAt(ply));
  String get anchorLabel => label(anchor+1);
  String get turn => root.split(' ')[1]=='w' ? 'белых' : 'чёрных';
  void seek(int n) {
    ply=n.clamp(pin,line.san.length);
    final target=ply<=0 ? 0 : (ply-1) ~/ 2 * 2;
    if (target!=anchor) {
      anchor=target;
      replies=const [];
      advice=null;
    }
  }

  void setAnchor(int index) {
    if(index<0 || index>=line.uci.length || index.isOdd) return;
    if (index!=anchor) {
      replies=const [];
      advice=null;
    }
    anchor=index;
    if(pin>index) pin=0;
    ply=index+1;
  }

  void _save() {
    _undo.add((line:line,ply:ply,anchor:anchor,pin:pin,goal:goal,advice:advice,cost:cost,replies:replies));
    if (_undo.length>24) _undo.removeAt(0);
  }

  bool undo() {
    if (!canUndo) return false;
    final f=_undo.removeLast();
    line=f.line;
    ply=f.ply;
    anchor=f.anchor;
    pin=f.pin;
    goal=f.goal;
    cost=f.cost;
    advice=f.advice;
    replies=f.replies;
    return true;
  }

  void _check(StrategyLab lab) {
    if(lab.cancel.isCancelled) throw StateError('Расчёт остановлен.');
  }

  ValidatedLine _splice(int at,ValidatedLine tail) {
    if(tail.startFen!=fenAt(at) || tail.truncated || tail.isEmpty) {
      throw const FormatException('Ветка не соответствует выбранной позиции.');
    }
    final uci=[...line.uci.take(at),...tail.uci];
    final full=LineValidator.validate(startFen:root,maxPlies:uci.length,
        line:EngineLine(multipv:1,depth:tail.depth,score:tail.score,pvUci:uci));
    if(full.truncated) throw const FormatException('Не удалось воспроизвести вариант.');
    return full;
  }

  String _fit(ValidatedLine full,StrategyGoal target,int spent) {
    if(!target.hasGoal && !target.future && target.limitCp==null && target.preferred.isEmpty) return '';
    final test=target.evaluate(full,cost:spent);
    if(test.exact) return 'Условия выполнены. ${test.detail}';
    final backup=target.fallback.isNotEmpty && target.evaluate(full,cost:spent,reserve:true).exact;
    return [test.detail,if(backup) 'Возможен запасной план.'].join(' ');
  }

  // Check each counterplan against a new MultiPV analysis of our response.
  // Replay our original continuation as well, even when it left the top 4.
  Future<ReplyStudy> _probe(Compass engine,ValidatedLine enemy) async {
    final pos=enemy.fens.first;
    final answers=await engine.variations(pos,count:4);
    final own=answers.isEmpty ? null : Decision.measure(pos,answers);
    final at=anchor+2;
    var continuity='';
    if(answers.isNotEmpty && line.uci.length>at) {
      final old=line.uci[at];
      final san=label(at+1);
      if(WhyNotService.parseMove(pos,old)==null) {
        continuity='Прежний ход $san теперь невозможен.';
      } else {
        final planned=answers.where((l)=>l.uci.first==old).firstOrNull ??
            (await engine.variations(pos,move:old)).first;
        final loss=Compass.loss(answers.first.score,planned.score,root.split(' ')[1]=='w');
        if(planned.score.isMate || answers.first.score.isMate) {
          continuity='Прежний ход $san · ${planned.score.format()} за белых. Лучший ответ · ${answers.first.score.format()}.';
        } else {
          continuity=loss<=20 ? 'Прежний ход $san остаётся близок к лучшему.' :
              'Прежний ход $san уступает ${answers.first.san.first} на ${pawnsText(loss)}.';
        }
      }
    }
    final head=LineValidator.validate(startFen:enemy.startFen,maxPlies:1,
        line:EngineLine(multipv:1,depth:enemy.depth,score:enemy.score,pvUci:enemy.uci));
    final combined=answers.isEmpty ? head : head.extendedBy(answers.first);
    final full=_splice(anchor+1,combined);
    final checked=await _checkpoint(engine,full,goal,cost,anchor+2);
    // A checkpoint can precede the defence. Keep that defence navigable.
    return ReplyStudy(CounterPlan(combined),checked.uci.length<full.uci.length ? full : checked,
        own,continuity,_fit(checked,goal,cost));
  }

  Future<ValidatedLine> _checkpoint(Compass engine,ValidatedLine full,StrategyGoal target,int spent,int min) async {
    if(!target.future || min>target.latest!*2) return full;
    return (await engine.assess(full,target,spent,minPlies:min)).line;
  }

  Future<void> investigate(StrategyLab lab,{void Function(String)? report}) async {
    final engine=Compass(lab,report ?? (_){});
    final enemy=await engine.variations(fenAt(anchor+1));
    final result=<ReplyStudy>[];
    for(final (i,l) in enemy.take(3).indexed) {
      report?.call('Проверяю ${l.san.first} · ${i+1} из ${enemy.length}');
      result.add(await _probe(engine,l));
    }
    _check(lab);
    replies=result;
  }

  void choose(ReplyStudy item) {
    _save();
    line=item.full;
    if(pin>anchor+1) pin=0;
    ply=math.min(anchor+3,line.uci.length);
    advice=item.summary;
    // The numbered alternatives still refer to the same decision.
  }

  Future<String> _fork(StrategyLab lab,String move,bool theirs) async {
    final at=theirs ? anchor+1 : anchor;
    if(Chess.fromSetup(Setup.parseFen(fenAt(at))).isGameOver) {
      throw const FormatException('Партия здесь уже закончилась.');
    }
    final uci=WhyNotService.parseMove(fenAt(at),move);
    if(uci==null) throw FormatException('Ход «$move» здесь невозможен или неоднозначен.');
    final wanted=engineUci(fenAt(at),uci);
    final engine=Compass(lab,(_){});
    if(theirs) {
      final cached=replies.where((s)=>s.reply.line.uci.first==wanted).firstOrNull;
      final item=cached ?? await _probe(engine,(await engine.variations(fenAt(at),move:wanted)).first);
      _check(lab);
      choose(item);
      return 'После $anchorLabel · ${item.reply.line.san.first}. ${item.summary}';
    }
    final result=await lab.check(fenAt(at),moves:[move]);
    final spent=(at==0 ? 0 : cost)+result.critical.lossCp;
    final full=await _checkpoint(engine,_splice(at,result.line),goal,spent,at+1);
    _check(lab);
    _save();
    line=full;
    cost=spent;
    pin=math.min(pin,at);
    ply=math.min(at+2,line.uci.length);
    replies=const [];
    advice='${result.summary} ${_fit(full,goal,cost)}'.trim();
    return advice!;
  }

  Future<String> _refine(String text,StrategyLab lab) async {
    final next=goal.refine(text);
    final engine=Compass(lab,(_){});
    final variants=await engine.variations(fenAt(anchor),count:5);
    if(variants.isEmpty) throw const FormatException('Вариант завершён.');
    ValidatedLine? best;
    Plan? idea;
    var bestCost=0;
    var bestValue=-1000000;
    for(final v in variants) {
      final loss=Compass.loss(variants.first.score,v.score,root.split(' ')[1]=='w');
      final spent=(anchor==0 ? 0 : cost)+loss;
      if(spent>(next.limitCp??100)) continue;
      final full=await _checkpoint(engine,_splice(anchor,v),next,spent,anchor+1);
      final fit=next.evaluate(full,cost:spent);
      if(!fit.exact) continue;
      final p=PlanComparer.plans(v.startFen,[v],[Compass.extractor.extract(v)],initialLoss:loss).first;
      if(next.style==PlanRisk.low && (p.risk!=PlanRisk.low || loss>35)) continue;
      final value=fit.value-loss+(p.risk==next.style ? 45 : 0);
      if(value>bestValue){
        bestValue=value;
        best=full;
        idea=p;
        bestCost=spent;
      }
    }
    _check(lab);
    if(best==null || idea==null) return 'Среди ${variants.length} вариантов цель не подтверждена. Исходная ветка сохранена.';
    final kept=line.uci[anchor]==best.uci[anchor];
    _save();
    goal=next;
    line=best;
    cost=bestCost;
    pin=math.min(pin,anchor);
    ply=math.min(anchor+4,line.uci.length);
    replies=const [];
    advice='${idea.title}. ${idea.idea} Оценка риска продолжения · ${idea.risk.label}.';
    final status=kept ? 'Первый ход остаётся тем же.' : 'Другой ход · $anchorLabel.';
    return '$status $advice ${best.formatted(maxPlies:anchor+6)}';
  }

  String _explainReply() {
    final at=anchor+2;
    if(line.san.length<=at) {
      return advice ?? 'После $anchorLabel в этой линии нет рассчитанной защиты.';
    }
    final tail=LineValidator.validate(startFen:fenAt(at),maxPlies:line.uci.length-at,
        line:EngineLine(multipv:1,depth:line.depth,score:line.score,pvUci:line.uci.sublist(at)));
    final plan=CounterPlan(tail).idea;
    return 'После ${label(at)} · ${tail.formatted(maxPlies:4)}. ${plan.title}. ${plan.idea}';
  }

  void record(String question,String answer) {
    history.add((question,answer));
    if(history.length>30) history.removeAt(0);
  }

  Future<String> ask(String question,StrategyLab lab,{String style=''}) async {
    _check(lab);
    final q=question.trim();
    final lower=q.toLowerCase().replaceAll('ё','е');
    final last=q.replaceAll(RegExp(r'[?!.,]+$'),'').split(RegExp(r'\s+')).last
        .replaceFirst(RegExp(r'^(?:\d+)?[.…]+'),'');
    final rank=RegExp(r'(?:перв|втор|трет|вариант [123]|ответ [123])').firstMatch(lower);
    String answer;
    if(RegExp(r'вернись|верни предыдущ|назад|отмени|undo').hasMatch(lower)) {
      answer=undo() ? 'Вернулись к варианту ${line.formatted(maxPlies:6)}.' : 'Это исходная ветка.';
    } else if(PlanDialogue.looksLikeMove(last) &&
        (q==last || RegExp(r'если|сыгра|проверь|почему не |вместо|ответ|^а |what if|…|\.\.').hasMatch(lower))) {
      final theirs=!RegExp(r'\bmy |(?:^| )я |мой ход|сыграю|пойду|отвечу').hasMatch(lower) &&
          (RegExp(r'соперник|противник|он |ответит|сыграет|сыграют|opponent|…|\.\.').hasMatch(lower) ||
           WhyNotService.parseMove(fenAt(anchor),last)==null);
      answer=await _fork(lab,last,theirs);
    } else if(rank!=null && RegExp(r'ответ|вариант|покажи|^а ').hasMatch(lower)) {
      if(replies.isEmpty) await investigate(lab);
      final i=rank[0]!.contains(RegExp('втор|2')) ? 1 : rank[0]!.contains(RegExp('трет|3')) ? 2 : 0;
      if(replies.length<=i) {
        answer='Проверено ответов · ${replies.length}. Такого номера нет.';
      } else {
        final item=replies[i];
        choose(item);
        answer=item.summary;
      }
    } else if(PositionLens.topic(q) case final topic?) {
      final rest=LineValidator.validate(startFen:fenAt(anchor),maxPlies:line.uci.length-anchor,
          line:EngineLine(multipv:1,depth:line.depth,score:line.score,pvUci:line.uci.sublist(anchor)));
      answer=PositionReport(PositionLens(rest.startFen),[rest]).response(topic);
    } else if(RegExp(r'изменил|поменял|разниц|сравни позиц|what changed').hasMatch(lower)) {
      answer=comparison.summary;
    } else if(RegExp(r'как ответить|чем ответить|что (?:мне )?ответить|какой (?:мой )?ответ|как защититься|что мне делать').hasMatch(lower) ||
        (advice!=null && RegExp(r'^(?:а )?(?:почему|зачем|в чем смысл|why)[?!. ]*$').hasMatch(lower))) {
      answer=_explainReply();
    } else if(RegExp(r'что задумал|угрож|угроз|что хочет|замысел|план соперника|его план|контригр|ответы соперника|threat|opponent').hasMatch(lower)) {
      if(replies.isEmpty) await investigate(lab);
      answer=replies.isEmpty ? 'После $anchorLabel партия завершена.' :
          'После $anchorLabel\n${replies.indexed.map((e)=>"${e.$1+1}. ${e.$2.reply.line.san.first} · ${e.$2.reply.goal} ${e.$2.reply.defence}").join("\n")}';
    } else if(RegExp(r'дальше|затем|потом|следующ|next').hasMatch(lower)) {
      if(ply==line.uci.length) {
        answer='Вариант закончился. Выберите более ранний ход или другой ответ.';
      } else {
        answer=SanFormatter.format(fenAt(ply),line.san.skip(ply).take(2).toList());
        seek(ply+2);
      }
    } else if(RegExp(r'надежнее|осторожнее|спокойнее|безопаснее|без риска').hasMatch(lower)) {
      answer=await _refine('низкий риск, $q',lab);
    } else if(RegExp(r'^(?:а |но )?(?:без |не хочу |сохрани |добавь |и |также |еще |with|without)').hasMatch(lower)
        && (StrategyGoal.parse(q).hasGoal || PlanRisk.requested(q)!=null)) {
      answer=await _refine(q,lab);
    } else {
      final plan=idea;
      final agent=PlanDialogue(root)..select(line,aim:plan.idea,risk:plan.risk.label)
          ..cursor=math.min(anchor,line.san.length)..history.addAll(history);
      answer=await agent.ask(q,lab,style:style,plan:plan.idea,watch:plan.risk.label,
        facts:{'change':comparison.summary,'target':goal.description,'selected':anchorLabel,
          if(advice!=null) 'branch':advice!});
    }
    _check(lab);
    record(q,answer);
    return answer;
  }
}
