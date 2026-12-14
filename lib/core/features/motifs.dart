import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import 'position_delta.dart';
import 'position_feature_extractor.dart';
import 'position_features.dart';

/// Position conditions are relative to the original player, even after
/// the turn changes. Events only count on that player's moves.
abstract final class Motifs {
  static const labels = <String, String>{
    'major_q': 'большинство на ферзевом фланге',
    'major_k': 'большинство на королевском фланге',
    'mobile_major': 'подвижное пешечное большинство',
    'two_wings': 'пешки на обоих флангах',
    'single_wing': 'все пешки на одном фланге',
    'pawn_center': 'пешечное превосходство в центре',
    'pawn_chain': 'длинная пешечная цепь',
    'phalanx': 'пешечная фаланга',
    'pawn_islands': 'разрозненные пешечные островки',
    'compact': 'связная пешечная масса',
    'tripled': 'строенные пешки',
    'split_double': 'изолированные сдвоенные пешки',
    'minority': 'слабое пешечное меньшинство',
    'backward': 'отсталая пешка',
    'weak_pair': 'две пешечные слабости',
    'second_front': 'слабости на двух флангах',
    'enemy_iso': 'изолятор у соперника',
    'enemy_back': 'отсталая пешка соперника',
    'enemy_double': 'сдвоенные пешки соперника',
    'enemy_run': 'проходная соперника',
    'runner_pair': 'две разнесённые проходные',
    'race': 'гонка проходных',
    'rook_passer': 'крайняя проходная',
    'central_pass': 'центральная проходная',
    'sixth': 'проходная на шестой',
    'on_brink': 'пешка в шаге от превращения',
    'blocked_pass': 'блокированная своя проходная',
    'king_escort': 'король сопровождает проходную',
    'square_rule': 'король вне квадрата пешки',
    'lever': 'встречное пешечное напряжение',
    'ram': 'заблокированная пешечная пара',
    'duo_space': 'пешечный перевес в пространстве',
    'advanced_chain': 'пешечная цепь на чужой половине',
    'fixed_center': 'закрытая центральная пара',
    'pawn_sym': 'зеркальная пешечная структура',
    'flank_lock': 'запертый фланг',
    'wedge_hole': 'дыра перед отсталой пешкой',
    'loose_pawn': 'беззащитная пешка под ударом',
    'isolate_target': 'давление на изолятор',
    'base_target': 'удар по основанию цепи',
    'head_target': 'давление на вершину цепи',
    'passed_block': 'конь блокирует проходную',
    'both_maj': 'встречные пешечные большинства',
    'central_island': 'изолированная пешечная пара в центре',
    'jamming': 'пешка в тылу соперника',
    'majority_rook': 'ладья за пешечным большинством',
    'center_grip': 'контроль большого центра',
    'all_center': 'полный контроль малого центра',
    'center_pair': 'фигуры на двух центральных полях',
    'hole_enemy': 'слабое поле в лагере соперника',
    'color_light': 'слабость белых полей',
    'color_dark': 'слабость чёрных полей',
    'both_colors': 'контроль диагоналей обоих цветов',
    'support_point': 'защищённый пешкой форпост',
    'knight_post': 'коневой форпост',
    'bishop_post': 'слон на форпосте',
    'enemy_post': 'форпост соперника',
    'invader': 'фигура в глубоком тылу',
    'space_control': 'перевес в контроле территории',
    'overprotect': 'избыточная защита',
    'deficit': 'недостаток защитников',
    'hanging_duo': 'две незащищённые фигуры',
    'overload': 'перегрузка защитника',
    'loose_back': 'беззащитная фигура на задней линии',
    'rook_trap': 'запертая в углу ладья',
    'domination': 'доминация над фигурой',
    'knight_bad': 'ограниченный конь соперника',
    'bishop_bad': 'плохой слон соперника',
    'knight_good': 'сильный конь',
    'knight_v_bad': 'сильный конь против плохого слона',
    'good_bishop': 'хороший слон',
    'bishop_long': 'слон на большой диагонали',
    'bishop_in': 'вторжение слона в тыл',
    'bishop_open': 'дальнобойный слон',
    'bishop_cage': 'запертый слон',
    'bishops_parallel': 'пара слонов на соседних диагоналях',
    'bishop_vs_pawns': 'разноцветные слоны с проходной',
    'bishops_edge': 'два слона против двух коней',
    'both_knights': 'два коня против пары слонов',
    'knights_link': 'взаимная защита коней',
    'knights_center': 'два коня в расширенном центре',
    'knights_net': 'кони контролируют общие поля',
    'minor_link': 'слон защищает коня',
    'queen_knight': 'ферзь и конь у короля',
    'heavy_battery': 'батарея ферзя и ладьи',
    'triple': 'утроение тяжёлых фигур',
    'alekhine': 'пушка Алехина',
    'rank_double': 'сдвоенные ладьи на одной горизонтали',
    'rook_behind_enemy': 'ладья в тылу чужой проходной',
    'rook_passive': 'пассивная ладья перед проходной',
    'rook_active': 'активная ладья в лагере соперника',
    'rook_cut': 'ладья отрезает короля по горизонтали',
    'rook_pressure': 'давление ладьи на слабую пешку',
    'contested': 'противостояние ладей на открытой линии',
    'file_control': 'единоличный контроль открытой линии',
    'open_two': 'две открытые вертикали',
    'open_near': 'открытая линия у короля соперника',
    'semi_near': 'полуоткрытая линия у короля соперника',
    'queen_active': 'активный ферзь в тылу',
    'queen_early': 'ранний выход ферзя',
    'queen_exposed': 'ферзь под ударом лёгкой фигуры',
    'queen_trapped': 'ферзь без безопасных отступлений',
    'queen_block': 'ферзь блокирует проходную',
    'queen_diag': 'ферзь на большой диагонали',
    'rook_bishop_pair': 'ладья и слон на одной цели',
    'double_pressure': 'двойное давление на фигуру',
    'crossfire': 'перекрёстный огонь слонов',
    'far_knight': 'конь вдали от своего короля',
    'king_home': 'король в центре при ферзях',
    'enemy_king_home': 'вражеский король в центре',
    'king_open': 'оголённый король соперника',
    'own_thin': 'слабое прикрытие своего короля',
    'full_shield': 'целое пешечное укрытие',
    'king_hole': 'бреши в рокировке соперника',
    'king_box': 'король соперника без полей отхода',
    'king_one': 'одно поле бегства у соперника',
    'king_net': 'матовая сеть',
    'king_ring': 'контроль полей вокруг короля',
    'force_edge': 'перевес сил у чужого короля',
    'no_luft': 'уязвимость последней горизонтали',
    'one_castle': 'преимущество в рокировке',
    'castle_duel': 'односторонние рокировки',
    'castle_lost': 'потеря обоих прав на рокировку',
    'king_front': 'король впереди своей проходной',
    'enemy_front': 'король блокирует чужую проходную',
    'king_side': 'ближняя оппозиция по горизонтали',
    'distant': 'дальняя оппозиция',
    'diagonal': 'диагональная оппозиция',
    'active_king': 'более активный король в окончании',
    'king_pawn': 'король атакует пешку',
    'royal_support': 'король защищает фигуру',
    'development_lead': 'перевес в развитии',
    'connected_army': 'все лёгкие фигуры развиты',
    'home_army': 'отставание соперника в развитии',
    'exchange_up': 'лишнее качество',
    'exchange_down': 'игра без качества',
    'bishop_imbalance': 'слон за три пешки',
    'knight_imbalance': 'конь за три пешки',
    'two_minor': 'две лёгкие фигуры за ладью',
    'rook_pawn': 'ладья и пешка против двух фигур',
    'queen_two': 'ферзь против двух ладей',
    'queen_three': 'три фигуры за ферзя',
    'pawnless': 'беспешечное окончание',
    'bare_king': 'одинокий король соперника',
    'rook_pawn_end': 'ладья с пешкой против ладьи',
    'queen_pawn_end': 'ферзь с пешкой против ферзя',
    'bishop_pawn_end': 'слон с пешкой против короля',
    'wrong_corner': 'не тот слон с крайней пешкой',
    'bn_mate': 'слон и конь против короля',
    'two_knights_end': 'два коня против короля',
    'rp_vs_p': 'ладья против пешки',
    'heavy_end': 'тяжёлофигурное окончание',
    'minor_end': 'легкофигурное окончание',
    'mixed_end': 'ладья и лёгкая фигура у каждой стороны',
    'equal_material': 'равный материал',
    'pure_piece': 'лишняя лёгкая фигура',
    'queenless_center': 'миттельшпиль без ферзей',
    'swap_bishop': 'размен слонов',
    'swap_knight': 'размен коней',
    'swap_rook': 'размен ладей',
    'take_bishop': 'обмен коня на слона',
    'take_knight': 'обмен слона на коня',
    'recapture': 'ответное взятие',
    'capture_in': 'взятие пешкой к центру',
    'capture_out': 'взятие пешкой от центра',
    'open_diag': 'вскрытие диагонали',
    'open_own': 'открытие линии своей ладье',
    'central_advance': 'продвижение центральной пешки',
    'lock_chain': 'фиксация пешечной цепи',
    'pawn_fork': 'пешечная вилка на две фигуры',
    'pawn_chase': 'прогнать фигуру пешкой',
    'pawn_fixer': 'подрыв основания цепи',
    'repair': 'распрямление сдвоенных пешек',
    'liquidate': 'ликвидация проходной',
    'new_chain': 'укрепление пешечной цепи',
    'undouble': 'разрушение сдвоения ладей соперника',
    'free_bishop': 'освобождение слона',
    'knight_return': 'возвращение коня с края',
    'retreat': 'отступление с темпом',
    'knight_raid': 'вторжение коня с шахом',
    'check_escape': 'уход королём из шаха',
    'check_counter': 'встречный шах',
    'check_interpose': 'перекрытие с контрударом',
    'check_take': 'взятие шахующей фигуры',
    'double_threat': 'шах с нападением на ферзя',
    'queen_chase': 'шах с нападением на ладью',
    'king_discover': 'вскрытый шах уходом короля',
    'castle_check': 'рокировка с шахом',
    'promo_check': 'превращение с шахом',
    'promote_capture': 'превращение со взятием',
    'en_check': 'шах взятием на проходе',
    'defend_new': 'защита атакованной фигуры',
    'rescue': 'спасение фигуры из-под удара',
    'block_line': 'перекрытие дальнобойной фигуры',
    'break_pin': 'избавление от абсолютной связки',
    'queen_tempo_attack': 'контратака на ферзя',
    'king_shelter': 'усиление прикрытия короля',
    'king_sprint': 'приближение короля к проходной',
    'artificial': 'искусственная рокировка',
    'double_tempo': 'два нападения с темпом',
    'knight_tour': 'длинный маршрут коня',
    'rook_switch': 'перевод ладьи на другой фланг',
    'queen_switch': 'перевод ферзя на другой фланг',
    'repeat': 'возврат к той же позиции',
    'triangle': 'треугольник короля',
    'transform': 'переход из атаки в окончание',
    'positional_sac': 'позиционная жертва',
    'dynamic': 'динамическая компенсация',
    'material_back': 'возврат пожертвованного материала',
    'pawn_roller': 'пешечный вал',
    'permanent_pin': 'длительная абсолютная связка',
    'fort_break': 'прорыв пешечного барьера королём',
    'under_fire': 'непрерывные нападения на короля',
  };

  static final _cache = Expando<Set<String>>();
  static Set<String> inLine(LineProfile p) {
    final fen = p.delta?.beforeFen;
    if (fen == null) return const {};
    return _cache[p] ??= replay(fen, p.uci);
  }

  static int distance(Square a, Square b) => math.max((a.file-b.file).abs(), (a.rank-b.rank).abs());
  static Set<String> read(Position pos, Side us) {
    final b = pos.board, them = us.opposite;
    final out = <String>{};
    void hit(String id, bool ok) { if (ok) out.add(id); }
    final k = b.kingOf(us)!, king = b.kingOf(them)!;
    final friends = b.bySide(us), foes = b.bySide(them);
    final ours = friends.squares, theirs = foes.squares;
    final own = (friends & b.pawns).squares.toList(), enemy = (foes & b.pawns).squares.toList();
    final bishops = (friends & b.bishops).squares.toList(), knights = (friends & b.knights).squares.toList();
    final rooks = (friends & b.rooks).squares.toList(), queens = (friends & b.queens).squares.toList();
    final minors = [...knights, ...bishops];
    final rivals = (foes & (b.bishops | b.knights)).squares.toList();
    final er = (foes & b.rooks).squares.toList(), eq = (foes & b.queens).squares.toList();
    final pawns = PawnSnapshot.of(b, us), other = PawnSnapshot.of(b, them);
    int row(Square s) => us == Side.white ? s.rank + 1 : 8 - s.rank;
    bool center(Square s) => (s.file == 3 || s.file == 4) && (row(s) == 4 || row(s) == 5);
    bool broad(Square s) => s.file >= 2 && s.file <= 5 && row(s) >= 3 && row(s) <= 6;
    bool left(Square s) => s.file <= 2;
    bool right(Square s) => s.file >= 5;
    bool wings(Iterable<Square> ps) => ps.any(left) && ps.any(right);
    int majority(bool Function(Square) f) => own.where(f).length - enemy.where(f).length;
    final q = majority(left), h = majority(right);
    bool ram(Square s) => enemy.any((z) => z.file == s.file && row(z) == row(s)+1);
    bool links(Square a, Square z) => (a.file-z.file).abs() == 1 && row(z) == row(a)+1;
    bool backed(Square s) => own.any((z) => links(z,s));
    bool supports(Square s) => own.any((z) => links(s,z));
    final runs = pawns.passed.map((n) => Square.parse(n)!).toList();
    final runners = other.passed.map((n) => Square.parse(n)!).toList();
    Square ahead(Square s) => Square.fromCoords(s.file, Rank(s.rank + (us == Side.white ? 1 : -1)));
    bool path(Square a, Square z) => between(a,z).isIntersected(b.occupied) == false;
    bool same(Square a, Square z) => (a.rank+a.file-z.file-z.rank).isEven;
    bool long(Square s) => s.rank == s.file || s.file+s.rank == 7;
    bool open(int f) => !b.pawns.squares.any((p) => p.file == f);
    bool attacked(Square s) => b.attacksTo(s, us).isNotEmpty;
    bool defended(Square s) => b.attacksTo(s, them).isNotEmpty;
    bool valuable(Square s) => b.roleAt(s) != Role.pawn && b.roleAt(s) != Role.king;
    SquareSet reach(Square s) => attacks(b.pieceAt(s)!, s, b.occupied);
    int mobility(Square s) => reach(s).squares.where((t) => !foes.has(t) && !attacked(t)).length;
    int bad(Square s) => enemy.where((p) => same(s,p)).length;
    bool badBishop(Square s) => b.roleAt(s)==Role.bishop && bad(s)>=3 && mobility(s)<=3;
    final targets = theirs.where(valuable).toList();
    final weak = {...other.isolated, ...other.backward}.map((n) => Square.parse(n)!).toList();
    hit('major_q',q>0);
    hit('major_k',h>0);
    hit('mobile_major',own.any((s) => (q>0 && left(s) || h>0 && right(s)) &&
        b.pieceAt(ahead(s))==null && !defended(ahead(s))));
    hit('two_wings',wings(own));
    hit('single_wing',b.pawns.size>=2 && (b.pawns.squares.every(left) || b.pawns.squares.every(right)));
    hit('pawn_center',majority(center)>0);
    hit('pawn_chain',own.any((s) => backed(s) && supports(s)));
    hit('phalanx',own.any((s) => row(s)>=4 && own.any((t) => t.rank==s.rank && t.file==s.file+1)));
    hit('pawn_islands',pawns.islands>=3);
    hit('compact',pawns.islands==1 && own.length>=3 && pawns.doubled.isEmpty);
    hit('tripled',own.any((s) => own.where((t) => s.file==t.file).length>=3));
    hit('split_double',pawns.isolated.any((n) => pawns.doubled.contains(n[0])));
    hit('minority',own.any((s) => (q<0 && left(s) || h<0 && right(s)) &&
        (pawns.isolated.contains(s.name) || pawns.backward.contains(s.name))));
    hit('backward',pawns.backward.isNotEmpty);
    hit('weak_pair',weak.length>=2);
    hit('second_front',wings(weak));
    hit('enemy_iso',other.isolated.isNotEmpty);
    hit('enemy_back',other.backward.isNotEmpty);
    hit('enemy_double',other.doubled.isNotEmpty);
    hit('enemy_run',runners.isNotEmpty);
    hit('runner_pair',runs.any((s) => runs.any((t) => (s.file-t.file).abs()>=3)));
    hit('race',runs.any((s) => row(s)>=5) && runners.any((s) => row(s)<=4));
    hit('rook_passer',runs.any((s) => s.file==0 || s.file==7));
    hit('central_pass',runs.any((s) => s.file==3 || s.file==4));
    hit('sixth',runs.any((s) => row(s)==6));
    hit('on_brink',own.any((s) => row(s)==7));
    hit('blocked_pass',runs.any((s) => foes.has(ahead(s))));
    hit('king_escort',runs.any((s) => distance(k,s)==1));
    hit('square_rule',runs.any((s) {
      final finish = Square.fromCoords(s.file, Rank(us==Side.white ? 7 : 0));
      final steps = 8-row(s)-(row(s)==2 ? 1 : 0);
      return path(s,finish) && b.pieceAt(finish)==null &&
          distance(king,finish)>steps+(pos.turn==them ? 1 : 0);
    }));
    hit('lever',own.any((s) => enemy.any((z) => links(s,z))));
    hit('ram',own.any(ram));
    hit('duo_space',own.where((s) => row(s)>=5).length>enemy.where((s) => row(s)<=4).length);
    hit('advanced_chain',own.any((s) => row(s)>=6 && backed(s)));
    hit('fixed_center',own.any((s) => center(s) && ram(s)));
    hit('pawn_sym',own.length>=2 && own.length==enemy.length &&
        own.every((s) => enemy.any((z) => z.file==s.file && s.rank+z.rank==7)));
    hit('flank_lock',[left,right].any((f) => own.where(f).where(ram).length>=2));
    final holes = PositionDelta.holes(b,them).map((s) => Square.parse(s)!).toList();
    hit('wedge_hole',enemy.any((s) => other.backward.contains(s.name) && holes.any((z) => z.file==s.file && row(z)==row(s)-1)));
    hit('loose_pawn',enemy.any((s) => attacked(s) && !defended(s)));
    hit('isolate_target',enemy.any((s) => other.isolated.contains(s.name) && attacked(s)));
    bool chainHead(Square s) => enemy.any((z) => links(s,z));
    bool chainBase(Square s) => enemy.any((z) => links(z,s));
    hit('base_target',enemy.any((s) => chainBase(s) && !chainHead(s) && attacked(s)));
    hit('head_target',enemy.any((s) => chainHead(s) && !chainBase(s) && attacked(s)));
    hit('passed_block',runners.any((s) => knights.any((n) => s.file==n.file && row(n)==row(s)-1)));
    hit('both_maj',q*h<0);
    hit('central_island',own.any((s) => s.file==3) && own.any((s) => s.file==4) &&
        !own.any((s) => s.file==2 || s.file==5));
    hit('jamming',own.any((s) => row(s)>=6 && enemy.any((z) => links(s,z))));
    hit('majority_rook',rooks.any((r) => own.any((s) => (q>0 && left(s) || h>0 && right(s)) &&
        r.file==s.file && row(r)<row(s) && path(r,s))));
    final posts = PositionDelta.outpostSquares(b,us);
    final all = [for (var i=0;i<64;i++) Square.fromCoords(File(i%8), Rank(i~/8))];
    hit('center_grip',all.where(broad).where(attacked).length>=12);
    hit('all_center',all.where(center).every(attacked));
    hit('center_pair',ours.where(center).where(valuable).length>=2);
    hit('hole_enemy',holes.any((s) => row(s)>=5 && attacked(s)));
    hit('color_light',holes.where((s) => (s.file+s.rank).isOdd && attacked(s)).length>=2);
    hit('color_dark',holes.where((s) => (s.file+s.rank).isEven && attacked(s)).length>=2);
    hit('both_colors',bishops.any((s) => bishops.any((z) => !same(s,z) && reach(s).size>=6 && reach(z).size>=6)));
    hit('support_point',posts.any((s) => b.pieceAt(Square.parse(s)!)==null));
    hit('knight_post',knights.any((s) => posts.contains(s.name)));
    hit('bishop_post',bishops.any((s) => posts.contains(s.name)));
    hit('enemy_post',PositionDelta.outpostSquares(b,them).any((n) => foes.has(Square.parse(n)!)));
    hit('invader',ours.any((s) => row(s)>=7 && valuable(s)));
    hit('space_control',all.where((s) => row(s)>=5 && attacked(s)).length >=
        4 + all.where((s) => row(s)<=4 && defended(s)).length);
    hit('overprotect',ours.any((s) => row(s)>=4 && b.attacksTo(s,us).size>=3 &&
        b.attacksTo(s,us).size>b.attacksTo(s,them).size));
    hit('deficit',targets.any((s) => b.attacksTo(s,us).size>b.attacksTo(s,them).size && defended(s)));
    hit('hanging_duo',targets.where((s) => !defended(s)).length>=2);
    hit('overload',theirs.any((s) => targets.where((z) => attacked(z) && b.attacksTo(z,them).size==1 &&
        b.attacksTo(z,them).has(s)).length>=2));
    hit('loose_back',targets.any((s) => row(s)==8 && !defended(s)));
    hit('rook_trap',er.any((s) => (s.file==0 || s.file==7) && (row(s)==1 || row(s)==8) && mobility(s)==0));
    hit('domination',targets.any((s) => mobility(s)==0 && reach(s).squares.where((z) => !foes.has(z)).length>=3));
    hit('knight_bad',rivals.any((s) => b.roleAt(s)==Role.knight && mobility(s)<=1 && row(s)<8));
    hit('bishop_bad',rivals.any(badBishop));
    hit('knight_good',knights.any((s) => posts.contains(s.name) && row(s)>=5 && reach(s).size>=6));
    hit('knight_v_bad',out.contains('knight_good') && out.contains('bishop_bad'));
    hit('good_bishop',bishops.any((s) => own.where((p) => same(s,p)).length<=1 && reach(s).size>=8));
    hit('bishop_long',bishops.any(long));
    hit('bishop_in',bishops.any((s) => row(s)>=6));
    hit('bishop_open',bishops.any((s) => reach(s).squares.any((t) => distance(s,t)>=5)));
    hit('bishop_cage',rivals.any((s) => b.roleAt(s)==Role.bishop && reach(s).squares.every(foes.has)));
    hit('bishops_parallel',bishops.any((s) => bishops.any((z) => distance(s,z)==1 && !same(s,z))));
    hit('bishop_vs_pawns',bishops.length==1 && (b.bishops & foes).size==1 &&
        !same(bishops.first,(b.bishops & foes).squares.first) && runs.isNotEmpty);
    hit('bishops_edge',bishops.length==2 && (b.knights & foes).size==2);
    hit('both_knights',knights.length==2 && (b.bishops & foes).size==2);
    hit('knights_link',knights.any((s) => (reach(s)&friends&b.knights).isNotEmpty));
    hit('knights_center',knights.where(broad).length>=2);
    hit('knights_net',knights.any((s) => knights.any((z) => z!=s && (reach(s)&reach(z)).size>=2)));
    hit('minor_link',knights.any((s) => bishops.any((z) => reach(z).has(s))));
    hit('queen_knight',queens.any((s) => distance(s,king)<=2) && knights.any((s) => distance(s,king)<=3));
    hit('heavy_battery',rooks.any((s) => (reach(s)&friends&b.queens).isNotEmpty));
    hit('triple',queens.any((s) => rooks.where((r) => r.file==s.file).length>=2 &&
        b.occupied.squares.where((z) => z.file==s.file && !rooks.contains(z) && z!=s)
            .every((z) => !rooks.any((r) => between(r,s).has(z)))));
    hit('alekhine',out.contains('triple') && queens.any((s) => rooks.where((r) =>
        r.file==s.file && row(s)<row(r)).length>=2));
    hit('rank_double',rooks.any((s) => rooks.any((r) => s!=r && r.rank==s.rank && path(s,r))));
    hit('rook_behind_enemy',rooks.any((r) => runners.any((s) => r.file==s.file && row(r)>row(s) && path(r,s))));
    hit('rook_passive',rooks.any((r) => runs.any((s) => r.file==s.file && row(r)>row(s) && path(r,s))));
    hit('rook_active',rooks.any((r) => row(r)>=6 && reach(r).squares.where(foes.has).isNotEmpty));
    hit('rook_cut',rooks.any((r) => row(r)>=5 && row(r)<row(king) &&
        reach(r).squares.where((s) => s.rank==r.rank).length==7));
    hit('rook_pressure',rooks.any((r) => weak.any(reach(r).has)));
    hit('contested',rooks.any((r) => open(r.file) && er.any((s) => r.file==s.file && path(r,s))));
    hit('file_control',rooks.any((r) => open(r.file) && ![...er,...eq].any((s) => r.file==s.file) &&
        reach(r).squares.any((z) => z.file==r.file && row(z)>=7)));
    hit('open_two',PositionDelta.openFiles(b).length>=2);
    hit('open_near',File.values.any((f) => (f-king.file).abs()<=1 && open(f)));
    hit('semi_near',PositionDelta.halfOpenFiles(b,us).any((f) => (f.codeUnitAt(0)-97-king.file).abs()<=1));
    hit('queen_active',queens.any((s) => row(s)>=6 && reach(s).isIntersected(foes)));
    hit('queen_early',queens.any((s) => row(s)>1) && minors.where((s) => row(s)==1).length>=3);
    hit('queen_exposed',eq.any((s) => minors.any((m) => reach(m).has(s))));
    hit('queen_trapped',eq.any((s) => attacked(s) && mobility(s)==0));
    hit('queen_block',queens.any((s) => runners.any((p) => p.file==s.file && row(s)+1==row(p))));
    hit('queen_diag',queens.any(long));
    hit('rook_bishop_pair',theirs.any((s) => rooks.any((r) => reach(r).has(s)) && bishops.any((r) => reach(r).has(s))));
    hit('double_pressure',targets.any((s) => b.attacksTo(s,us).size>=2));
    hit('crossfire',bishops.where((s) => (reach(s)&kingAttacks(king)).isNotEmpty).length>=2);
    hit('far_knight',knights.any((s) => distance(s,k)>=6 && row(s)>=5));
    final zone = kingAttacks(king).squares;
    final exits = zone.where((s) => !foes.has(s) && !attacked(s)).length;
    final guards = PositionDelta.shield(b,them), shield = PositionDelta.shield(b,us);
    final attackers = ours.where((s) => valuable(s) && reach(s).isIntersected(kingAttacks(king))).length;
    final defenders = targets.where((s) => reach(s).isIntersected(kingAttacks(king))).length;
    bool flank(Square s) => s.file<=2 || s.file>=5;
    hit('king_home',!flank(k) && eq.isNotEmpty && row(k)<=2);
    hit('enemy_king_home',!flank(king) && queens.isNotEmpty && row(king)>=7);
    hit('king_open',guards==0 && friends.size>2 && queens.isNotEmpty);
    hit('own_thin',shield<2 && eq.isNotEmpty);
    hit('full_shield',shield>=3 && flank(k) && row(k)==1);
    hit('king_hole',flank(king) && row(king)==8 && guards<=1 && b.queens.isNotEmpty);
    hit('king_box',exits==0 && attackers>0);
    hit('king_one',exits==1 && attackers>0);
    hit('king_net',exits<=1 && attackers>=2 && zone.where(attacked).length>=2);
    hit('king_ring',zone.where(attacked).length>=3);
    hit('force_edge',attackers>=2 && attackers>defenders);
    hit('no_luft',row(king)==8 && zone.where((s) => row(s)==7).every((s) => foes.has(s) || attacked(s)) &&
        [...rooks,...queens].any((s) => reach(s).squares.any((z) => row(z)==8)));
    bool tucked(Square s) => s.file==2 || s.file==6;
    hit('one_castle',row(k)==1 && tucked(k) && !flank(king) && row(king)==8);
    hit('castle_duel',row(k)==1 && row(king)==8 && tucked(k) && k.file==king.file);
    final rights = pos.fen.split(' ')[2];
    hit('castle_lost',!rights.contains(RegExp(us==Side.white ? '[KQ]' : '[kq]')) &&
        row(k)==1 && !flank(k) && rooks.length==2);
    hit('king_front',runs.any((s) => k.file==s.file && row(k)>row(s) && path(k,s)));
    hit('enemy_front',runners.any((s) => k.file==s.file && row(k)+1==row(s)));
    final dx=(k.file-king.file).abs(), dy=(k.rank-king.rank).abs();
    final count=b.occupied.size-b.pawns.size-2;
    if (count<=4 && b.queens.isEmpty) {
      hit('king_side',dy==0 && dx==2);
      hit('distant',(dx==0 && (dy==4 || dy==6)) || (dy==0 && (dx==4 || dx==6)));
      hit('diagonal',dx==dy && dx.isEven && dx>=2);
      hit('active_king',broad(k) && !broad(king) && row(k)>=4);
    }
    hit('king_pawn',enemy.any((s) => distance(k,s)==1));
    hit('royal_support',ours.any((s) => valuable(s) && distance(k,s)==1 && defended(s)));
    hit('development_lead',minors.length==rivals.length && minors.where((s) => row(s)>1).length>=
        rivals.where((s) => row(s)<8).length+2);
    hit('connected_army',minors.length==4 && minors.every((s) => row(s)>1));
    hit('home_army',rivals.where((s) => row(s)==8).length>=3 && minors.where((s) => row(s)>1).length>=2);
    final dr=rooks.length-er.length, dm=minors.length-rivals.length, dp=own.length-enemy.length;
    final dq=queens.length-eq.length;
    hit('exchange_up',dq==0 && dr==1 && dm == -1);
    hit('exchange_down',dq==0 && dr == -1 && dm==1);
    hit('bishop_imbalance',dq==0 && dr==0 && dm==1 && dp == -3 && bishops.length>(b.bishops&foes).size);
    hit('knight_imbalance',dq==0 && dr==0 && dm==1 && dp == -3 && knights.length>(b.knights&foes).size);
    hit('two_minor',dq==0 && dm==2 && dr == -1);
    hit('rook_pawn',dq==0 && dr==1 && dm == -2 && dp==1);
    hit('queen_two',dq==1 && dr == -2 && dm==0);
    hit('queen_three',dq == -1 && dm==3 && dr==0);
    hit('pawnless',b.pawns.isEmpty && count<=4);
    hit('bare_king',foes.size==1);
    hit('rook_pawn_end',count==2 && rooks.length==1 && er.length==1 && own.length==1 && enemy.isEmpty);
    hit('queen_pawn_end',count==2 && queens.length==1 && eq.length==1 && own.length==1 && enemy.isEmpty);
    hit('bishop_pawn_end',count==1 && bishops.length==1 && own.length==1 && enemy.isEmpty);
    hit('wrong_corner',bishops.length==1 && own.length==1 && (own.first.file==0 || own.first.file==7) &&
        !same(bishops.first,Square.fromCoords(own.first.file,Rank(us==Side.white ? 7 : 0))));
    hit('bn_mate',foes.size==1 && friends.size==3 && bishops.length==1 && knights.length==1);
    hit('two_knights_end',foes.size==1 && friends.size==3 && knights.length==2);
    hit('rp_vs_p',count==1 && rooks.length==1 && own.isEmpty && enemy.length==1);
    hit('heavy_end',count<=4 && b.queens.isNotEmpty && b.rooks.isNotEmpty && minors.isEmpty && rivals.isEmpty);
    hit('minor_end',count<=4 && b.knights.isNotEmpty && b.bishops.isNotEmpty && b.queens.isEmpty && b.rooks.isEmpty);
    hit('mixed_end',count==4 && rooks.length==1 && er.length==1 && minors.length==1 && rivals.length==1);
    hit('equal_material',dr==0 && dq==0 && dm==0 && dp==0);
    hit('pure_piece',dr==0 && dq==0 && dm==1 && dp==0);
    hit('queenless_center',b.queens.isEmpty && count>=8);
    return out;
  }

  static Set<String> _pins(Board b, Side side) => {
    for (final p in PositionFeatureExtractor.pins(b, side))
      if (p.key.endsWith(b.kingOf(side)!.name)) p.key,
  };

  static Set<String> events(Position pos, NormalMove m, Position next) {
    final us=pos.turn, them=us.opposite;
    final b=pos.board, a=next.board, from=m.from;
    final role=b.roleAt(from)!;
    final k=a.kingOf(us)!;
    final to=role==Role.king ? k : m.to;
    final out=<String>{};
    void hit(String id, bool ok) { if (ok) out.add(id); }
    final pawn=role==Role.pawn, castle=role==Role.king && distance(from,to)>1;
    final takes=b.sideAt(to)==them;
    final ep=pawn && from.file!=to.file && !takes;
    int row(Square s) => us==Side.white ? s.rank+1 : 8-s.rank;
    final reach=attacks(a.pieceAt(to)!,to,a.occupied);
    final targets=(reach & a.bySide(them)).squares.where((s) => roleValue(a.roleAt(s)!)>=3);
    final reply=next.isCheck;
    final change=PositionDelta.compute(pos.fen,next.fen);
    hit('capture_in',pawn && from.file!=to.file && (2*to.file-7).abs()<(2*from.file-7).abs());
    hit('capture_out',pawn && from.file!=to.file && (2*to.file-7).abs()>(2*from.file-7).abs());
    hit('open_diag',(a.bishops & a.bySide(us)).squares.any((s) => s!=to && between(s,from).isIntersected(a.occupied)==false &&
        attacks(a.pieceAt(s)!,s,a.occupied).squares.any((z) => between(s,z).has(from))));
    hit('open_own',change.filesOpened.any((f) => a.piecesOf(us,Role.rook).squares.any((s) => s.file.name==f)));
    hit('central_advance',pawn && from.file==to.file && (to.file==3 || to.file==4));
    hit('lock_chain',pawn && a.piecesOf(them,Role.pawn).squares.any((s) => s.file==to.file && row(s)==row(to)+1) &&
        a.piecesOf(us,Role.pawn).squares.any((s) => distance(s,to)==1 && s.file!=to.file && s.rank!=to.rank));
    hit('pawn_fork',pawn && targets.length>=2);
    hit('pawn_chase',pawn && targets.isNotEmpty && m.promotion==null);
    hit('pawn_fixer',pawn && (reach&a.piecesOf(them,Role.pawn)).squares.any((s) =>
        pawnAttacks(them,s).isIntersected(a.piecesOf(them,Role.pawn)) &&
        !pawnAttacks(us,s).isIntersected(a.piecesOf(them,Role.pawn))));
    hit('repair',pawn && from.file!=to.file && b.piecesOf(us,Role.pawn).squares.any((s) =>
        s!=from && s.file==from.file) && !b.piecesOf(us,Role.pawn).squares.any((s) => s.file==to.file));
    hit('liquidate',takes && b.roleAt(to)==Role.pawn && PawnSnapshot.of(b,them).passed.contains(to.name));
    hit('new_chain',pawn && reach.isIntersected(a.piecesOf(us,Role.pawn)) && m.promotion==null);
    bool doubled(Board board) {
      final r=board.piecesOf(them,Role.rook).squares;
      return r.any((s) => r.any((z) => z!=s && s.file==z.file && between(s,z).isIntersected(board.occupied)==false));
    }
    hit('undouble',doubled(b) && !doubled(a));
    hit('free_bishop',a.piecesOf(us,Role.bishop).squares.any((s) => s!=to &&
        attacks(a.pieceAt(s)!,s,a.occupied).size>=attacks(b.pieceAt(s)!,s,b.occupied).size+3));
    hit('knight_return',role==Role.knight && (from.file==0 || from.file==7) && to.file>=2 && to.file<=5);
    hit('retreat',row(to)<row(from) && (reply || targets.isNotEmpty));
    hit('knight_raid',role==Role.knight && row(to)>=6 && reply);
    hit('check_escape',pos.isCheck && role==Role.king);
    hit('check_counter',pos.isCheck && reply);
    hit('check_interpose',pos.isCheck && role!=Role.king && !takes && !ep && targets.isNotEmpty);
    hit('check_take',pos.isCheck && pos.checkers.has(to));
    hit('double_threat',reply && reach.isIntersected(a.piecesOf(them,Role.queen)));
    hit('queen_chase',reply && reach.isIntersected(a.piecesOf(them,Role.rook)));
    hit('king_discover',role==Role.king && !castle && reply);
    hit('castle_check',castle && reply);
    hit('promo_check',m.promotion!=null && reply);
    hit('promote_capture',m.promotion!=null && takes);
    hit('en_check',ep && reply);
    hit('defend_new',(reach & a.bySide(us)).squares.any((s) => s!=from && b.sideAt(s)==us &&
        roleValue(b.roleAt(s)!)>=3 && b.attacksTo(s,them).isNotEmpty && !b.attacksTo(s,us).has(from)));
    hit('rescue',roleValue(role)>=3 && b.attacksTo(from,them).isNotEmpty && a.attacksTo(to,them).isEmpty);
    hit('block_line',a.bySide(us).squares.any((s) => s!=to && b.sideAt(s)==us &&
        b.attacksTo(s,them).squares.any((attacker) => between(attacker,s).has(to))));
    hit('break_pin',_pins(b,us).difference(_pins(a,us)).isNotEmpty);
    hit('queen_tempo_attack',b.attacksTo(from,them).isNotEmpty && reach.isIntersected(a.piecesOf(them,Role.queen)));
    hit('king_shelter',PositionDelta.shield(a,us)>PositionDelta.shield(b,us));
    hit('king_sprint',role==Role.king && !castle && PawnSnapshot.of(a,them).passed.any((s) =>
        distance(k,Square.parse(s)!)<distance(from,Square.parse(s)!)));
    hit('fort_break',role==Role.king && row(to)>row(from) && row(to)>=5 &&
        a.piecesOf(them,Role.pawn).squares.any((s) => row(s)<row(to) && (s.file-to.file).abs()==1));
    return out;
  }

  /// State conditions must hold at the chosen checkpoint in future mode.
  /// Move and sequence conditions describe the path taken to reach it.
  static Set<String> replay(String fen, List<String> moves, {bool endpoint=false}) {
    Position pos=Chess.fromSetup(Setup.parseFen(fen));
    final us=pos.turn, them=us.opposite;
    final start=pos.board;
    final out=<String>{};
    final seen=<String>{fen.split(' ').take(4).join(' ')};
    final pieces=<Role>[], own=<NormalMove>[];
    final pawnFiles=<int>{};
    final pinRun=<String,int>{};
    final delta=PositionFeatureExtractor.materialBalance(start);
    var checks=0, pressure=0, down=0;
    var earlierAttack=false, castled=false;
    NormalMove? last;
    Role? previousVictim;
    for (final u in moves) {
      final m=Move.parse(u);
      if (m is! NormalMove || !pos.isLegal(m)) return {};
      final next=pos.play(m);
      final b=pos.board, a=next.board;
      final r=b.roleAt(m.from)!;
      final victim=b.sideAt(m.to)==pos.turn.opposite ? b.roleAt(m.to) : null;
      if (!seen.add(next.fen.split(' ').take(4).join(' '))) out.add('repeat');
      if (pos.turn==us) {
        if (!endpoint) out.addAll(read(next,us));
        out.addAll(events(pos,m,next));
        if (last!=null && last.to==m.to && previousVictim!=null && victim!=null) {
          out.add('recapture');
          if (previousVictim==victim) {
            if (victim==Role.bishop) out.add('swap_bishop');
            if (victim==Role.knight) out.add('swap_knight');
            if (victim==Role.rook) out.add('swap_rook');
          }
        }
        if (r==Role.knight && victim==Role.bishop) out.add('take_bishop');
        if (r==Role.bishop && victim==Role.knight) out.add('take_knight');
        if (r==Role.king && distance(m.from,m.to)>1) castled=true;
        final k=a.kingOf(us)!;
        if (!castled && r!=Role.pawn && k.rank==(us==Side.white ? 0 : 7) && start.kingOf(us)!.file==4 &&
            pieces.contains(Role.king) && (r==Role.rook || pieces.contains(Role.rook)) &&
            a.piecesOf(us,Role.rook).squares.any((s) => s.rank==k.rank &&
                (k.file==6 && s.file==5 || k.file==2 && s.file==3))) out.add('artificial');
        final newHits=a.bySide(them).squares.where((s) => roleValue(a.roleAt(s)!)>=3 &&
            a.attacksTo(s,us).has(m.to) && !b.attacksTo(s,us).has(m.from));
        pressure=newHits.isEmpty ? 0 : pressure+1;
        if (pressure>=2) out.add('double_tempo');
        checks=next.isCheck ? checks+1 : 0;
        if (checks>=3) out.add('under_fire');
        if ((m.from.file-m.to.file).abs()>=4) {
          if (r==Role.rook) out.add('rook_switch');
          if (r==Role.queen) out.add('queen_switch');
        }
        if (own.length>=2 && pieces.last==r && pieces[pieces.length-2]==r &&
            own.last.to==m.from && own[own.length-2].to==own.last.from) {
          if (r==Role.knight && m.to!=own.last.from) out.add('knight_tour');
          if (r==Role.king && m.to==own[own.length-2].from) out.add('triangle');
        }
        if (r==Role.pawn && victim==null) pawnFiles.add(m.to.file);
        if (pawnFiles.any((f) => pawnFiles.contains(f+1) && pawnFiles.contains(f+2))) out.add('pawn_roller');
        final pins=_pins(a,them);
        pinRun.removeWhere((key,_) => !pins.contains(key));
        for (final key in pins) {
          if (pinRun.update(key,(n) => n+1,ifAbsent: () => 1)>=3) out.add('permanent_pin');
        }
        pieces.add(r);
        own.add(m);
      }
      final balance=(PositionFeatureExtractor.materialBalance(a)-delta)*(us==Side.white ? 1 : -1);
      final king=a.kingOf(them)!;
      final fire=kingAttacks(king).squares.where((s) => a.attacksTo(s,us).isNotEmpty).length>=3;
      if (earlierAttack && a.queens.isEmpty && a.occupied.size-a.pawns.size<=8) out.add('transform');
      if (fire && a.queens.isNotEmpty) earlierAttack=true;
      if (balance<0) {
        down++;
        if (down>=3 && (fire || next.isCheck && next.turn==them)) out.add('dynamic');
        if (down>=5 && !fire && PositionDelta.outpostSquares(a,us).length>PositionDelta.outpostSquares(start,us).length) {
          out.add('positional_sac');
        }
      } else {
        if (down>=2) out.add('material_back');
        down=0;
      }
      last=m;
      previousVictim=victim;
      pos=next;
    }
    out.addAll(read(pos,us));
    return out;
  }
}
