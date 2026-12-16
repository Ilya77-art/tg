import 'package:dartchess/dartchess.dart';

import '../chess/line_validator.dart';
import '../features/motifs.dart';
import '../features/position_delta.dart';
import '../features/position_feature_extractor.dart';
import '../features/position_themes.dart';
import '../matching/heuristic_ranker.dart';
import '../matching/query_intents.dart';
import 'plan_comparer.dart';

/// Separate objectives from optional preferences and constraints that must
/// hold even when switching to the contingency plan.
class StrategyGoal {
  StrategyGoal._(this.text);
  final String text;
  List<QueryIntent> requiredIdeas = [], preferred = [], fallback = [];
  final squares = <(Role,Square)>[];
  final opposing = <(Role,Square)>[];
  final forbidden = <(Role,Square)>[];
  PlanRisk? style;
  int? limitCp, earliest, latest;
  bool pressure = false, easy = false, resources = false, profitableFallback = false;
  bool get prefersPractical => pressure || easy || resources;
  bool get future => latest != null;
  bool get hasGoal => requiredIdeas.isNotEmpty || squares.isNotEmpty || opposing.isNotEmpty || forbidden.isNotEmpty;
  static const _numbers = {
    'один':1, 'два':2, 'три':3, 'четыре':4, 'пять':5, 'шесть':6, 'семь':7,
    'восемь':8, 'девять':9, 'десять':10, 'одиннадцать':11, 'двенадцать':12,
    'тринадцать':13, 'четырнадцать':14, 'пятнадцать':15, 'шестнадцать':16,
    'семнадцать':17, 'восемнадцать':18, 'девятнадцать':19, 'двадцать':20,
    'пару':2,
  };
  static final _count = RegExp('(?<![а-я])(${_numbers.keys.join("|")})(?= *(?:ход|своих ход|[-–—]))');

  static String normalize(String text) => text.toLowerCase().replaceAll('ё','е')
      .replaceAll(RegExp(r'\s+'),' ').trim()
      .replaceAllMapped(_count,(m)=>_numbers[m[1]].toString())
      .replaceAllMapped(RegExp(r'(\d+) своих ход'),(m) => '${m[1]} ход')
      .replaceAllMapped(RegExp(r'(?<![а-я])(?:в течение|не более чем за|максимум за) (\d+) ход'),(m)=>'за ${m[1]} ход')
      .replaceAll(RegExp(r'(?<![а-я])(?:если не выйдет|если не получится|если атака не получится)[, ]+(?:то )?'),'иначе ')
      .replaceAll(RegExp(r'(?<![а-я])(?:не хочу|не будем|не надо) (?:менять|разменивать) ферзей'),'без размена ферзей')
      .replaceAll(RegExp(r'(?<![а-я])(?:не хочу|не будем|не надо) жертвовать'),'без жертвы');

  static final _time = RegExp(r'(?<![а-яa-z])(?:через|за|спустя|in|на)\s*(\d+)(?:\s*(?:-|–|—|до|to)\s*(\d{1,2}))?\s*(?:ход|moves?|turns?)');
  static final _loss = RegExp(r'(?:потер[а-я]*|уступ[а-я]*|хуже|допуск|лимит|цена|loss|не (?:более|больше)|максимум|(?<![а-я])до(?=\s+\d))[^\d.;]{0,30}(\d+(?:[.,]\d+)?)\s*(cp|сантипеш[а-я]*|сот[а-я]*|целых|пеш[а-я]*)?');
  static final _place = RegExp(r'(конь|коня|ладья|ладью|ладьи|слон|слона|ферзь|ферзя|король|короля|пешка|пешку|пешки|knight|bishop|rook|queen|king|pawn)\s+(?:на|on)\s+([a-h][1-8])');
  static final _split = RegExp(r'запасн[а-я]* (?:план|вариант)|иначе|с возможностью|в случае (?:отпора|неудачи)|если (?:не (?:выйдет|получится)|атака не получится)|fallback|otherwise');
  static final _prefer = RegExp(r'желательно|по возможности|лучше всего|предпочтительно|preferably|ideally');
  static final _pressure = RegExp(r'психологическ[а-я]* давлен|сложн[а-я]* защит[а-я]* (?:для|у) соперник|застав[а-я]* соперник[а-я]* (?:ошиб|искать)|трудно защититься|максимум давления|practical pressure');
  static final _simple = RegExp(r'практическ[а-я]* сложност|человеческ[а-я]* сложност|прост[а-я]* (?:в исполнении|для меня|план)|легко играть|проще сыграть|easy to play');
  static final _hidden = RegExp(r'скрыт[а-я]* (?:ресурс|возможност|иде|угроз)|неочевидн[а-я]* (?:ход|ресурс)|hidden resources');
  static bool routes(String raw) {
    final s=normalize(raw);
    if(RegExp(r'^план на 1[0-5] ход[а-я]*[?.!]*$').hasMatch(s)) return false;
    final placement=_place.hasMatch(s) && !RegExp(
        r'сразу|сработает ли|почему|можно ли|если сейчас|зачем|что будет|проверь мой план|почему не').hasMatch(s);
    final style = PlanRisk.requested(s);
    final wantsPlan = style != null && (RegExp(r'(?<![а-я])(?:план|игра|играть|сыграть|рисковать|сыграем|рискну|рискнуть)').hasMatch(s) ||
        QueryIntentParser.parse(s).isEmpty);
    return wantsPlan || placement || [_time,_loss,_split,_prefer,_pressure,_simple,_hidden].any((r) => r.hasMatch(s)) ||
        RegExp(r'дерево (?:решений|планов|вариантов)|будущ[а-я]* позиц|стратегический компас|поиск по цели').hasMatch(s);
  }

  factory StrategyGoal.parse(String raw) {
    final g=StrategyGoal._(raw.trim());
    var q=normalize(raw);
    g.pressure=_pressure.hasMatch(q);
    g.easy=_simple.hasMatch(q);
    g.resources=_hidden.hasMatch(q);
    g.style=PlanRisk.requested(q.split(_split).first);
    for(final re in [_pressure,_simple,_hidden]) { q=q.replaceAll(re,' '); }
    final time=_time.firstMatch(q);
    if(time!=null) {
      final a=int.parse(time[1]!), b=int.parse(time[2]??time[1]!);
      if(a<1 || a>b || b>15) throw const FormatException('Укажите срок от 1 до 15 своих ходов по возрастанию.');
      g.earliest=time[0]!.startsWith('за') && time[2]==null ? 1 : a;
      g.latest=b;
      q=q.replaceFirst(time[0]!,' ');
    }
    final cap=_loss.firstMatch(q);
    if(cap!=null) {
      final value=double.parse(cap[1]!.replaceAll(',','.'));
      final inCp=RegExp(r'^cp|^сантипеш|^сот').hasMatch(cap[2]??'');
      if (!value.isFinite || value > 10000) throw const FormatException('Уточните допустимую потерю оценки.');
      g.limitCp=(value*(inCp ? 1 : 100)).round();
      q=q.replaceFirst(cap[0]!,' ');
    }
    final split=_split.firstMatch(q);
    if(split!=null) {
      final reserve=q.substring(split.end).split(RegExp(r',?\s+если ')).first;
      g.profitableFallback=RegExp(r'выгодн|лучш|перевес|преимущ|better').hasMatch(reserve);
      g.fallback=QueryIntentParser.parse(reserve);
      if(g.fallback.isEmpty) throw const FormatException('Уточните запасной план, например «иначе перейти в эндшпиль».');
      q=q.substring(0,split.start);
    }
    final prefer=_prefer.firstMatch(q);
    if(prefer!=null) {
      g.preferred=QueryIntentParser.parse(q.substring(prefer.end));
      q=q.substring(0,prefer.start);
    }
    q=q.replaceAllMapped(_place,(m) {
      final role=switch(m[1]) {
        'конь'||'коня'||'knight'=>Role.knight,
        'ладья'||'ладью'||'ладьи'||'rook'=>Role.rook,
        'слон'||'слона'||'bishop'=>Role.bishop,
        'ферзь'||'ферзя'||'queen'=>Role.queen,
        'король'||'короля'||'king'=>Role.king,
        _=>Role.pawn,
      };
      final before=q.substring(0,m.start);
      final after=q.substring(m.end);
      final theirs=RegExp(r'(?:соперник[а-я]*|противник[а-я]*|чуж[а-я]*|вражеск[а-я]*|enemy) $').hasMatch(before) ||
          RegExp(r'^ (?:у )?(соперник|противник)').hasMatch(after);
      final negative=RegExp(r'(?:^| )(?:без|не|кроме|without|no) $').hasMatch(before);
      if(negative && theirs) throw const FormatException('Уточните условие для чужой фигуры на поле.');
      (theirs ? g.opposing : negative ? g.forbidden : g.squares).add((role,Square.parse(m[2]!)!));
      if(role==Role.pawn && RegExp(r'изолированн[а-я]* $').hasMatch(before)) return 'пешка';
      return ' ';
    });
    g.requiredIdeas=QueryIntentParser.parse(q).where((i)=>i.weight>=.5).toList();
    if(g.future && !g.hasGoal && g.style==null && !g.prefersPractical && g.preferred.isEmpty) throw const FormatException('Какую позицию искать? Укажите фигуру и поле или тему из каталога.');
    return g;
  }

  /// Keep the original deadline, side, exclusions and backup plan when
  /// the player adds a constraint in the middle of a conversation.
  StrategyGoal refine(String addition) {
    final extra = StrategyGoal.parse(addition);
    final copy = StrategyGoal._('$text, $addition');
    copy.requiredIdeas = {...requiredIdeas,...extra.requiredIdeas}.toList();
    copy.preferred = [...preferred,...extra.preferred];
    copy.fallback = extra.fallback.isEmpty ? [...fallback] : [...extra.fallback];
    copy.profitableFallback = extra.fallback.isEmpty ? profitableFallback : extra.profitableFallback;
    copy.style = extra.style ?? style;
    copy.limitCp = extra.limitCp ?? limitCp;
    copy.earliest = extra.earliest ?? earliest;
    copy.latest = extra.latest ?? latest;
    copy.easy = easy || extra.easy;
    copy.pressure = pressure || extra.pressure;
    copy.resources = resources || extra.resources;
    copy.squares.addAll({...squares,...extra.squares});
    copy.opposing.addAll({...opposing,...extra.opposing});
    copy.forbidden.addAll({...forbidden,...extra.forbidden});
    if (copy.squares.any(copy.forbidden.contains)) {
      throw const FormatException('Одно поле одновременно требуется и исключено. Уточните цель.');
    }
    return copy;
  }

  static const roles={Role.pawn:'пешка',Role.knight:'конь',Role.bishop:'слон',Role.rook:'ладья',Role.queen:'ферзь',Role.king:'король'};
  String get description => [
    if(hasGoal) 'Нужно · ${[
      if(requiredIdeas.isNotEmpty) QueryIntent.describe(requiredIdeas),
      for(final (r,s) in squares) "${roles[r]} на ${s.name}",
      for(final (r,s) in opposing) "у соперника ${roles[r]} на ${s.name}",
      for(final (r,s) in forbidden) "исключить · ${roles[r]} на ${s.name}",
    ].join(', ')}',
    if(preferred.isNotEmpty) 'Желательно · ${QueryIntent.describe(preferred)}',
    if(fallback.isNotEmpty) 'Запасной план · ${QueryIntent.describe(fallback)}${profitableFallback ? ' с перевесом' : ''}',
    if(future) earliest==latest ? 'Своих ходов · $latest' : 'Своих ходов · $earliest–$latest',
    if(limitCp!=null) 'Допустимая потеря · ${(limitCp!/100).toStringAsFixed(2)} пешки',
    if(pressure) 'Сложная защита для соперника',
    if(easy) 'Простота исполнения',
    if(resources) 'Поиск скрытых ресурсов',
    if(style!=null) style!.label,
  ].join('\n');

  /// Evaluate the same checkpoint for all wishes. A transient event can
  /// count along the way, but a desired structure must still be there.
  GoalFit evaluate(ValidatedLine line, {required int cost, bool reserve=false}) {
    final pos=Chess.fromSetup(Setup.parseFen(line.endFen));
    final b=pos.board, side=Setup.parseFen(line.startFen).turn;
    final wanted=(reserve ? [...fallback,...requiredIdeas.where((q)=>q.negated || q.id==Intents.queensKept)] : requiredIdeas)
        .where((q)=>q.weight>=.5).toList();
    final missed=<String>[], met=<String>[];
    if (limitCp!=null && cost>limitCp!) missed.add('потеря выше лимита');
    final turn=(line.uci.length+1)~/2;
    if(future && (turn<earliest! || turn>latest!)) missed.add('срок не достигнут');
    for(final (r,s) in forbidden) {
      (b.sideAt(s)==side && b.roleAt(s)==r ? missed : met).add('исключить · ${roles[r]} на ${s.name}');
    }
    if(!reserve) {
      for(final (r,s) in opposing) {
        (b.sideAt(s)==side.opposite && b.roleAt(s)==r ? met : missed).add('у соперника ${roles[r]} на ${s.name}');
      }
      for(final (r,s) in squares) {
        (b.sideAt(s)==side && b.roleAt(s)==r ? met : missed).add('${roles[r]} на ${s.name}');
      }
    }
    late final p=const PositionFeatureExtractor().extract(line);
    late final end=Motifs.replay(line.startFen,line.uci,endpoint:true);
    late final state=PositionThemes.read(b);
    double fit(QueryIntent q) {
      if((future || reserve) && !q.negated) {
        if(Motifs.labels.containsKey(q.id)) return end.contains(q.id) ? 1 : 0;
        if(PositionThemes.labels.containsKey(q.id)) return state.contains(q.arg==null?q.id:'${q.id}_${q.arg}') ? 1 : 0;
        if(q.id==Intents.endgame) return p.phaseEnd=='endgame'||state.any((s)=>s.startsWith('pure_')) ? 1 : 0;
        if(q.id==Intents.passedPawn) return PawnSnapshot.of(b,side).passed.isNotEmpty ? 1 : 0;
        if(q.id==Intents.isolatedPawn) return [side,side.opposite].any((s)=>PawnSnapshot.of(b,s).isolated.isNotEmpty) ? 1 : 0;
        if(q.id=='central_duo') {
          final pawns=b.piecesOf(side,Role.pawn);
          return (side==Side.white ? ['d4','e4'] : ['d5','e5']).every((s)=>pawns.has(Square.parse(s)!)) ? 1 : 0;
        }
        if(q.id==Intents.outpost) return PositionDelta.outpostSquares(b,side).isNotEmpty ? 1 : 0;
        if(q.id==Intents.mate) return pos.isCheckmate && pos.turn!=side ? 1 : 0;
        if(q.id=='doubled_rooks') {
          final rs=b.piecesOf(side,Role.rook).squares;
          return rs.any((r) => rs.any((z)=>r!=z && r.file==z.file && (between(r,z)&b.occupied).isEmpty)) ? 1 : 0;
        }
      }
      if(q.negated && q.id==Intents.pieceSacrifice) {
        if([...p.material.sacrifices,...p.material.unsoundSacrifices].any((s)=>s.byWhite==p.moverWhite && s.kind!='pawn')) return 1;
      }
      return HeuristicRanker.intentScore(q,p);
    }
    bool ok(QueryIntent q)=>q.negated?fit(q)<.5:fit(q)>=.6;
    for(final q in QueryIntent.bestOf(wanted,fit)) {
      (ok(q) ? met : missed).add(q.label);
    }
    if(reserve && profitableFallback && line.score.pov(white:side==Side.white).sortValue<30) missed.add('нет перевеса');
    if(reserve && fallback.isEmpty) missed.add('без запасного плана');
    final bonus=QueryIntent.bestOf(preferred,fit).where(ok).map((q)=>q.label).toList();
    return GoalFit(met,missed,bonus);
  }
}

class GoalFit {
  const GoalFit(this.met,this.missed,this.bonus);
  final List<String> met,missed,bonus;
  bool get exact => missed.isEmpty;
  int get value => 100*met.length - 200*missed.length + 15*bonus.length;
  String get detail => [
    if(met.isNotEmpty) 'Совпало · ${met.join(', ')}',
    if(missed.isNotEmpty) 'Не выполнено · ${missed.join(', ')}',
    if(bonus.isNotEmpty) 'Пожелания · ${bonus.join(', ')}',
  ].join('\n');
}
