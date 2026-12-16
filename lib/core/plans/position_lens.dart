import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import '../chess/line_validator.dart';
import '../engine/engine_models.dart';
import '../features/board_ideas.dart';
import '../features/pawn_structures.dart';
import '../features/position_delta.dart';
import '../search/move_facts.dart';
import '../search/why_not.dart';
import 'compass.dart';

const _names = {
  Role.king:'Король', Role.queen:'Ферзь', Role.rook:'Ладья',
  Role.bishop:'Слон', Role.knight:'Конь', Role.pawn:'Пешка',
};
String _squares(Iterable<Square> squares) => squares.map((s)=>s.name).join(', ');
String _decimal(int cp) => (cp/100).toStringAsFixed(2).replaceAll('.', ',');
Board _board(String fen) => Setup.parseFen(fen).board;

enum Support {
  board('На доске'), line('В варианте'), repeated('В нескольких ответах'),
  guess('Гипотеза'), failed('Не повторилось в расчёте');
  const Support(this.label);
  final String label;
}

class Activity {
  Activity(this.square, this.role, this.free, this.guards, this.targets, this.central, this.attacked);
  final Square square;
  final Role role;
  final List<Square> free, guards, targets, central;
  final bool attacked;
  String get title => '${_names[role]} ${square.name}';

  // Compare inactivity relative to the mobility expected of the role.
  // A low-mobility defender can still be doing essential work.
  int get priority {
    final baseline = switch(role) {
      Role.knight => 5, Role.bishop => 7, Role.rook => 8, _ => 13,
    };
    return ((baseline - free.length)*100/baseline).round() -
        guards.length*17 - targets.length*14 - central.length*9;
  }
  String get detail => [
    'Полей для манёвра вне боя чужих пешек · ${free.length}.',
    if (central.isNotEmpty) 'Контроль центра · ${_squares(central)}.',
    if (guards.isNotEmpty) 'Единственная защита · ${_squares(guards)}.',
    if (targets.isNotEmpty) 'Атакует фигуры на ${_squares(targets)}.',
    if (attacked) 'Под боем.',
  ].join(' ');

  static Activity at(Board b, Square s) {
    final p=b.pieceAt(s)!;
    final side=p.color, enemy=side.opposite;
    final reach=attacks(p,s,b.occupied);
    return Activity(s,p.role,[
      for(final d in reach.diff(b.bySide(side)).squares)
        if((pawnAttacks(side,d)&b.piecesOf(enemy,Role.pawn)).isEmpty) d,
    ],[
      for(final d in (reach&b.bySide(side)).squares)
        if(b.attacksTo(d,side).size==1 && b.attacksTo(d,enemy).isNotEmpty) d,
    ],(reach&b.bySide(enemy)).diff(b.pawns).squares.toList(),[
      for(final d in ['d4','e4','d5','e5']) if(reach.has(Square.parse(d)!)) Square.parse(d)!,
    ],b.attacksTo(s,enemy).isNotEmpty);
  }
}

/// One snapshot of the actual board. No null moves or guessed opponent turns.
class PositionLens {
  PositionLens(this.fen): pos=Chess.fromSetup(Setup.parseFen(fen));
  final String fen;
  final Position pos;

  static String? topic(String question) {
    final q=question.trim().toLowerCase().replaceAll('ё','е');
    if(RegExp(r'худш[а-я]* фигур|пассивн[а-я]* фигур|какую фигуру улучш|улучши.*фигур|чья фигура хуже|какая фигура хуже').hasMatch(q)) return 'pieces';
    if(RegExp(r'пешечн[а-я]* структур|структур[а-я]* пешек|какие пешки слабы').hasMatch(q)) return 'structure';
    if(RegExp(r'какие размены|кого (?:стоит )?(?:разменять|менять)|оцен[иа].*размен|выгодны ли размены').hasMatch(q)) return 'trades';
    if(RegExp(r'идеальн[а-я]* расстанов|куда (?:мне )?стремиться|целев[а-я]* (?:позици|расстанов)|к какой позиции').hasMatch(q)) return 'target';
    if(RegExp(r'главный вопрос|разбери позицию|диагностика позиции|что происходит на доске|оцени позицию').hasMatch(q)) return 'summary';
    return null;
  }
  Board get board=>pos.board;
  Side get us=>pos.turn;
  Side get them=>us.opposite;
  late final structure=PawnStructureClassifier.classify(board);
  late final material=PositionDelta.compute(fen,fen).materialBefore;
  late final legal=MoveFactsAnalyzer.legalMoves(pos);
  late final pieces=<Activity>[
    for(final s in board.bySide(us).diff(board.pawns|board.kings).squares) Activity.at(board,s),
  ]..sort((a,b)=>b.priority.compareTo(a.priority));
  late final loose=[
    for(final p in pieces)
      if(p.attacked && board.attacksTo(p.square,us).isEmpty) p,
  ];
  String get turn=>'Ход ${us==Side.white ? "белых":"чёрных"}';
  String get balance=>material==0 ? 'Материал равен' :
      'Лишний материал у ${material>0?"белых":"чёрных"} · ${material.abs()}';
  String get question {
    if(pos.isCheckmate) return 'Мат. Где можно было защититься раньше?';
    if(pos.isGameOver) return 'Партия завершена. Вернитесь к предыдущей позиции.';
    if(pos.isCheck) return 'Как выйти из шаха и сохранить инициативу?';
    if(legal.length==1) return 'Что изменится после единственного легального хода?';
    if(loose.isNotEmpty) return '${loose.first.title} под боем. Как защититься или создать встречную угрозу?';
    final enemyPassers=PawnSnapshot.of(board,them).passed;
    if(enemyPassers.isNotEmpty) return 'Как сдержать проходную на ${enemyPassers.first}?';
    final mine=PawnSnapshot.of(board,us);
    if(mine.passed.isNotEmpty) return 'Можно ли продвинуть проходную на ${mine.passed.first}?';
    if(mine.isolated.isNotEmpty) return 'Как использовать или прикрыть изолированную пешку ${mine.isolated.first}?';
    if(structure!=null) return 'Какой план подходит к структуре «${structure!.name}»?';
    if(pieces.isNotEmpty && pieces.first.priority>=65) {
      return 'Как ввести в игру фигуру с ${pieces.first.square.name}?';
    }
    return 'Где можно улучшить позицию и что ответит соперник?';
  }

  String features(Side side) {
    final b=board;
    final center=[for(final n in ['d4','e4','d5','e5'])
      if(b.attacksTo(Square.parse(n)!,side).isNotEmpty) n];
    final posts=PositionDelta.outpostSquares(b,side);
    final open=PositionDelta.halfOpenFiles(b,side);
    final undefended=[for(final s in b.bySide(side).diff(b.kings).squares)
      if(b.attacksTo(s,side.opposite).isNotEmpty && b.attacksTo(s,side).isEmpty) s];
    return [
      center.isEmpty?'Четыре поля центра вне контроля.':'Под контролем · ${center.join(", ")}.',
      if(undefended.isNotEmpty) 'Без защиты под боем · ${_squares(undefended)}.',
      if(posts.isNotEmpty) 'Поля под форпост · ${posts.take(4).join(", ")}.',
      if(open.isNotEmpty) 'Полуоткрытые линии · ${open.join(", ")}.',
      if(b.queens.isNotEmpty) 'Пешек перед королём · ${PositionDelta.shield(b,side)} из 3.',
    ].join(' ');
  }

  String pawns(Side side) {
    final p=PawnSnapshot.of(board,side);
    return [
      'Пешечных островков · ${p.islands}.',
      if(p.isolated.isNotEmpty) 'Изолированные · ${p.isolated.join(", ")}.',
      if(p.doubled.isNotEmpty) 'Сдвоенные · ${p.doubled.join(", ")}.',
      if(p.passed.isNotEmpty) 'Проходные · ${p.passed.join(", ")}.',
      if(p.backward.isNotEmpty) 'Возможные отсталые · ${p.backward.join(", ")}.',
    ].join(' ');
  }

  String plan(Side side) {
    final s=structure;
    if(s==null) return 'Именованная структура не распознана.';
    return s.planFor(side).replaceAll(';', '.').replaceAll(': ', ' · ');
  }
}

class InsightStep {
  const InsightStep(this.line,this.ply,this.note);
  final ValidatedLine line;
  final int ply;
  final String note;
  String get label=>'${SanFormatter.moveLabel(line.startFen,ply-1)} ${line.san[ply-1]}';
  NormalMove get move=>Move.parse(line.uci[ply-1])! as NormalMove;
}

class RouteEvidence {
  RouteEvidence(this.piece,this.line,this.path,this.ply,this.after,this.cost);
  final Activity piece, after;
  final ValidatedLine line;
  final List<Square> path;
  final int ply,cost;
  String get title=>path.map((s)=>s.name).join(' → ');
  int get gain=>after.free.length-piece.free.length;
  String get detail=>[
    'Подвижность · ${piece.free.length} → ${after.free.length}.',
    if(after.targets.isNotEmpty) 'Давление на ${_squares(after.targets)}.',
    if(after.central.isNotEmpty) 'Контроль полей ${_squares(after.central)}.',
    if(after.attacked) 'На конечном поле фигура под боем.',
    if(cost>=5000) 'Есть разница в матовых оценках.'
    else if(cost>0) 'Уступает первому варианту на ${_decimal(cost)}.',
  ].join(' ');
}

/// Only an observed capture followed by a recapture of the capturing
/// piece counts here. Offers, unrelated captures and castling do not.
class Trade {
  Trade(this.line,this.ply,this.given,this.taken,this.square);
  final ValidatedLine line;
  final int ply;
  final Role given,taken;
  final Square square;
  String get title=>'${_names[given]} за ${const {
    Role.knight:"коня",Role.bishop:"слона",Role.queen:"ферзя",Role.rook:"ладью",Role.pawn:"пешку"
  }[taken]} на ${square.name}';
  static List<Trade> find(ValidatedLine l,Side us) {
    final out=<Trade>[];
    for(var i=0;i+1<l.san.length;i++) {
      if(!l.san[i].contains('x') || !l.san[i+1].contains('x')) continue;
      final move=Move.parse(l.uci[i])! as NormalMove;
      final reply=Move.parse(l.uci[i+1])! as NormalMove;
      if(move.to!=reply.to || move.promotion!=null) continue;
      final b=_board(i==0?l.startFen:l.fens[i-1]);
      final a=b.roleAt(move.from)!, z=b.roleAt(move.to)??Role.pawn;
      if(a==Role.pawn && z==Role.pawn) continue;
      final mine=b.sideAt(move.from)==us;
      out.add(Trade(l,i+2,mine?a:z,mine?z:a,move.to));
      i++;
    }
    return out;
  }
}

class PositionReport {
  PositionReport(this.lens,Iterable<ValidatedLine> input,{this.responses=const []}) {
    final seen=<String>{};
    for(final l in input) {
      if(l.startFen!=lens.fen || l.isEmpty || l.truncated || l.uci.length!=l.fens.length) continue;
      if(seen.add(engineUci(lens.fen,l.uci.first))) lines.add(l);
    }
    int rank(ValidatedLine l)=>l.score.pov(white:lens.us==Side.white).sortValue;
    lines.sort((a,b)=>rank(b).compareTo(rank(a)));
  }
  final PositionLens lens;
  final lines=<ValidatedLine>[];
  final List<ValidatedLine> responses;
  ValidatedLine? get first=>lines.firstOrNull;
  late final decision=Decision.measure(lens.fen,lines);
  late final trades=[for(final line in lines) ...Trade.find(line,lens.us)];
  late final chain=first==null ? <InsightStep>[] : explain(first!);
  late final routes=_routes();
  late final goal=_target();
  // Prefer an actual improvement over simply naming a blocked corner rook.
  late final candidate=lens.pieces.where((p)=>routes.any((r)=>r.piece==p &&
      r.gain>0 && r.cost<=45 && !r.after.attacked)).firstOrNull ??
      lens.pieces.where((p)=>routes.any((r)=>r.piece==p && r.gain>0 && !r.after.attacked)).firstOrNull ??
      lens.pieces.firstOrNull;
  RouteEvidence? bestRoute(Activity p) {
    final possible=routes.where((r)=>r.piece==p);
    return possible.where((r)=>r.gain>0 && !r.after.attacked).firstOrNull ?? possible.firstOrNull;
  }
  int cost(ValidatedLine l)=>Compass.loss(first!.score,l.score,lens.us==Side.white);

  String get question {
    if(lens.pos.isGameOver || lens.pos.isCheck || first==null) return lens.question;
    final score=first!.score.pov(white:lens.us==Side.white);
    if(score.isMate) return score.sortValue>0 ? 'Как довести атаку до мата?' : 'Где можно было избежать матовой сети?';
    if(lens.legal.length==1 || lens.loose.isNotEmpty) return lens.question;
    final move=Move.parse(first!.uci.first)! as NormalMove;
    if(lines.length>1 && decision.gap>=90) {
      return 'Почему ${first!.san.first} сильнее ${lines[1].san.first}?';
    }
    if(lens.board.roleAt(move.from)==Role.pawn &&
        (pawnAttacks(lens.us,move.to)&lens.board.piecesOf(lens.them,Role.pawn)).isNotEmpty) {
      return 'Что даёт подрыв ${first!.san.first} и как изменится центр?';
    }
    if(trades.isNotEmpty && trades.first.line==first && trades.first.ply==2) {
      return 'Выгодно ли менять фигуры на ${trades.first.square.name}?';
    }
    if(goal case final route?) return 'Как перевести фигуру с ${route.piece.square.name} на ${route.after.square.name} и что ответит соперник?';
    return lens.question;
  }

  String response(String topic) {
    final l=first;
    final proof=l==null?'':' ${l.formatted(maxPlies:6)}.';
    switch(topic) {
      case 'pieces':
        final p=candidate;
        if(p==null) return 'Лёгких и тяжёлых фигур у стороны хода нет.';
        final r=bestRoute(p);
        return 'Кандидат на улучшение · ${p.title}. ${p.detail} '
            + (r==null?'В линии улучшения не найдено.':'${r.title}. ${r.detail} ${r.line.formatted(maxPlies:r.ply)}.');
      case 'trades':
        if(trades.isEmpty) return 'В этой ветке нет немедленного обмена фигур. Проверьте другие ходы в разделе «Размены».';
        final t=trades.first;
        return '${t.title}. ${verdict(t)} ${t.line.formatted(maxPlies:t.ply)}.';
      case 'structure':
        return '${lens.structure?.name??"Пешки"}. ${lens.pawns(lens.us)} Типовой план · ${lens.plan(lens.us)}';
      case 'target':
        return '${goal?.title??"Расстановка в варианте"}. $destination. ${l?.formatted(maxPlies:targetPly)??""}';
      default:
        return '$question ${lens.balance}. ${lens.features(lens.us)}$proof';
    }
  }

  String get contrast {
    if(first==null) return 'Для проверки гипотезы нужен расчёт.';
    if(lens.legal.length==1) return 'Единственный легальный ход · ${first!.san.first}.';
    if(lines.length<2) return 'Рассчитан один ход. Оценить альтернативы пока нельзя.';
    final a=first!, b=lines[1];
    if(a.score.isMate || b.score.isMate) return '${a.san.first} · ${a.score.format()} против ${b.san.first} · ${b.score.format()}. Оценки за белых.';
    return '${a.san.first} и ${b.san.first} отличаются на ${_decimal(cost(b))} пешки. '
        'В пределах 0,40 от первого · ${decision.good} из ${lines.length} проверенных.';
  }

  List<(Square,Square)> defenders(ValidatedLine l) {
    final b=_board(l.fens.first);
    return [
      for(final p in lens.loose)
        if(b.pieceAt(p.square)==lens.board.pieceAt(p.square))
          for(final s in b.attacksTo(p.square,lens.us).squares) (s,p.square),
    ];
  }

  // Capture the immediate mechanism of each move, including a discovered
  // line released by a different piece and a reply that attacks the mover.
  List<InsightStep> explain(ValidatedLine l,{int limit=6}) {
    final steps=<InsightStep>[];
    Position pos=lens.pos;
    for(var i=0;i<math.min(limit,l.san.length);i++) {
      final m=Move.parse(l.uci[i])! as NormalMove;
      final next=pos.play(m);
      final before=pos.board, b=next.board;
      final side=pos.turn, enemy=side.opposite;
      final castle=l.san[i].startsWith('O-O');
      final d=castle?b.kingOf(side)!:m.to;
      final p=b.pieceAt(d)!;
      final hits=attacks(p,d,b.occupied);
      final targets=(hits&b.bySide(enemy)).diff(b.kings).squares.toList();
      final reveals=<String>[];
      for(final sq in before.bySide(side).diff(before.pawns|before.kings).squares) {
        if(before.attacksTo(sq,enemy).isEmpty || before.attacksTo(sq,side).isNotEmpty) continue;
        if(sq==m.from) {
          if(b.attacksTo(d,enemy).isEmpty) reveals.add('${_names[p.role]} уходит из-под удара с ${sq.name}.');
        } else if(b.attacksTo(sq,side).isNotEmpty) {
          final from=b.attacksTo(sq,side).squares.first;
          reveals.add('${_names[b.roleAt(from)]} с ${from.name} теперь защищает ${sq.name}.');
        } else if(b.attacksTo(sq,enemy).isEmpty) {
          reveals.add('Атака на ${sq.name} снята.');
        }
      }
      for(final from in (b.bySide(side)&(b.bishops|b.rooks|b.queens)).squares) {
        if(from==d || before.pieceAt(from)!=b.pieceAt(from)) continue;
        final piece=b.pieceAt(from)!;
        final opened=attacks(piece,from,b.occupied).diff(attacks(piece,from,before.occupied));
        final newHits=(opened&b.bySide(enemy)).squares;
        if(newHits.isNotEmpty) reveals.add('${_names[piece.role]} с ${from.name} теперь атакует ${_squares(newHits)}.');
      }
      final ideas=BoardIdeas.after(pos,m,next);
      final center=['d4','e4','d5','e5'].where((s)=>hits.has(Square.parse(s)!));
      final facts=<String>[
        if(next.isCheckmate) 'Мат.' else if(next.isCheck) 'Шах королю на ${b.kingOf(enemy)!.name}.',
        if(l.san[i].contains('x')) before.roleAt(m.to)==null ? 'Взятие на проходе.' :
            'Взятие на ${m.to.name} · ${_names[before.roleAt(m.to)]!.toLowerCase()}.',
        ...reveals,
        if(ideas.isNotEmpty && !next.isCheckmate && !ideas.containsKey('check_capture')) ideas.values.first,
        if(targets.isNotEmpty) 'Под ударом · ${_squares(targets)}.',
        if(!castle && center.isNotEmpty) 'Контроль центра с ${d.name} · ${center.join(", ")}.',
        if(castle) 'Король переходит на ${d.name}, ладья выходит из угла.',
        if(!castle) '${_names[p.role]} занимает ${d.name}.',
      ];
      steps.add(InsightStep(l,i+1,facts.take(castle || facts.length<=1 ? 2 : math.min(2,facts.length-1)).join(' ')));
      pos=next;
    }
    return steps;
  }

  // Track the original piece, not an arbitrary piece of the same role.
  // Stop when captured, and account for the rook moving during castling.
  List<RouteEvidence> _routes() {
    final result=<RouteEvidence>[];
    for(final piece in lens.pieces) {
      for(final l in lines) {
        final path=[piece.square];
        for(var i=0;i<math.min(20,l.uci.length);i++) {
          final m=Move.parse(l.uci[i])! as NormalMove;
          final b=_board(l.fens[i]);
          if(i.isOdd && m.to==path.last) break;
          if(i.isEven) {
            if(m.from==path.last) {
              path.add(m.to);
            } else if(l.san[i].startsWith('O-O') && piece.role==Role.rook && b.roleAt(path.last)!=Role.rook) {
              path.add(Square.fromCoords(File(l.san[i].startsWith('O-O-O')?3:5),path.last.rank));
            }
          }
          if(b.sideAt(path.last)!=lens.us || b.roleAt(path.last)!=piece.role) break;
          if(path.length==1 || path.last==path.first || (i.isEven && i+1<l.uci.length)) continue;
          final after=Activity.at(b,path.last);
          final row=RouteEvidence(piece,l,List.of(path),i+1,after,cost(l));
          if(row.gain>0 || after.central.length>piece.central.length ||
              after.targets.length>piece.targets.length) result.add(row);
        }
      }
    }
    int value(RouteEvidence r)=>r.gain*7+r.after.central.length*4+r.after.targets.length*3-
        (r.after.attacked?22:0)-r.cost-r.ply;
    result.sort((a,b)=>value(b).compareTo(value(a)));
    return result;
  }

  RouteEvidence? _target() => routes.where((r)=>r.line==first && !r.after.attacked && r.gain>0).firstOrNull;
  int get targetPly=>goal?.ply ?? math.min(20,first?.san.length??0);
  String get destination {
    final l=first;
    if(l==null) return 'Нет проверенной расстановки.';
    final b=_board(l.fens[targetPly-1]);
    return [for(final role in [Role.knight,Role.bishop,Role.rook,Role.queen,Role.king])
      if(b.piecesOf(lens.us,role).isNotEmpty) '${_names[role]} · ${_squares(b.piecesOf(lens.us,role).squares)}',
    ].join('   ');
  }

  bool? reaches(ValidatedLine branch) {
    final r=goal;
    if(r==null || branch.startFen!=lens.fen || branch.truncated || branch.isEmpty ||
        branch.uci.first!=r.line.uci.first) return null;
    if(branch.fens.length<r.ply && !Chess.fromSetup(Setup.parseFen(branch.endFen)).isGameOver) return null;
    final b=_board(branch.fens[math.min(r.ply,branch.fens.length)-1]);
    return b.piecesOf(lens.us,r.piece.role).has(r.after.square);
  }
  int get matches=>responses.where((l)=>reaches(l)==true).length;
  Support get support {
    if(goal==null || responses.isEmpty) return goal==null?Support.guess:Support.line;
    if(matches>=2) return Support.repeated;
    if(matches==0 && responses.every((l)=>reaches(l)==false)) return Support.failed;
    return Support.line;
  }

  ValidatedLine? alternative(Trade trade) {
    for(final line in lines) {
      if(line==trade.line || line.san.length<trade.ply) continue;
      final b=_board(line.fens[trade.ply-1]);
      if(b.piecesOf(lens.us,trade.given).size>=lens.board.piecesOf(lens.us,trade.given).size &&
          b.piecesOf(lens.them,trade.taken).size>=lens.board.piecesOf(lens.them,trade.taken).size) return line;
    }
    return null;
  }

  String verdict(Trade trade) {
    final other=alternative(trade);
    if(other==null) return 'К этому ходу нет сопоставимой линии с сохранением обеих фигур.';
    final later=trades.where((t)=>t.line==other && t.ply>trade.ply && t.given==trade.given &&
        t.taken==trade.taken && t.square==trade.square).firstOrNull;
    final timing=later==null?'':'В другом варианте этот размен происходит позже, после ${other.san[later.ply-1]}. ';
    final a=trade.line.score.pov(white:lens.us==Side.white);
    final b=other.score.pov(white:lens.us==Side.white);
    if(a.isMate || b.isMate) return 'Сравните матовые оценки обоих вариантов.';
    final diff=a.cp!-b.cp!;
    if(diff.abs()<=20) return '${timing}Оценки близки. Разница · ${_decimal(diff.abs())}.';
    return '${timing}Линия с разменом ${diff>0?"сильнее":"слабее"} на ${_decimal(diff.abs())} для стороны хода.';
  }

  static bool baseNeedsQuiet(PositionLens lens,List<ValidatedLine> lines) =>
      lines.isNotEmpty && lines.every((l)=>Trade.find(l,lens.us).any((t)=>t.ply<=4));

  static Future<PositionReport> probe(PositionLens lens,Compass engine) async {
    if(lens.pos.isGameOver) return PositionReport(lens,[]);
    engine.report('Сравниваю первые ходы');
    final lines=[...await engine.variations(lens.fen,count:5)];
    final seen=lines.map((l)=>engineUci(lens.fen,l.uci.first)).toSet();
    final moves=MoveFactsAnalyzer.all(lens.pos);
    final limited=lens.pieces.where((p)=>moves.any((m)=>m.from==p.square) &&
        !moves.any((m)=>m.from==p.square && seen.contains(m.uci))).firstOrNull;
    final extras=<String>{
      ...moves.where((m)=>m.captured!=null && m.captured!=Role.pawn && !seen.contains(m.uci))
          .take(2).map((m)=>m.uci),
      ...(moves.where((m)=>m.from==limited?.square && !seen.contains(m.uci)).toList()
          ..sort((a,b)=>a.sacrifice.compareTo(b.sacrifice))).take(1).map((m)=>m.uci),
    };
    if(baseNeedsQuiet(lens,lines)) {
      final quiet=moves.where((m)=>m.captured==null && !m.check && !seen.contains(m.uci)).firstOrNull;
      if(quiet!=null) extras.add(quiet.uci);
    }
    for(final move in extras) {
      engine.report('Проверяю альтернативу · $move');
      lines.addAll(await engine.variations(lens.fen,move:move));
    }
    final base=PositionReport(lens,lines);
    final best=base.first;
    if(best==null) return base;
    engine.report('Проверяю расстановку против разных ответов');
    final replies=await engine.variations(best.fens.first,count:3);
    final full=<ValidatedLine>[];
    for(final tail in replies) {
      final prefix=[best.uci.first,...tail.uci];
      final path=LineValidator.validate(startFen:lens.fen,maxPlies:prefix.length,
        line:EngineLine(multipv:1,depth:tail.depth,score:tail.score,pvUci:prefix));
      if(!path.truncated && path.san.length>1) full.add(path);
    }
    if(engine.lab.cancel.isCancelled) throw StateError('Расчёт остановлен.');
    return PositionReport(lens,lines,responses:full);
  }
}
