import 'package:chess_lens/core/agent/chess_agent.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:flutter_test/flutter_test.dart';

import '../matching/matching_fixtures.dart';
import 'fake_tool_llm.dart';

void main() {
  const ctx = AgentContext(fen: evansFen, opening: 'C50 Джуоко пиано');

  test('rules route explicit requests at once, without the model', () async {
    final llm = FakeToolLlm();
    final agent = ChessAgent(router: llm);
    Future<AgentRoute> r(String q) => agent.route(q, ctx);
    expect((await r('почему нельзя Сxf7?')).move, 'c4f7');
    expect((await r('почему нельзя Сxf7?')).tool, AgentTool.whyNot);
    expect((await r('какие здесь планы?')).tool, AgentTool.comparePlans);
    expect((await r('найди новинку')).tool, AgentTool.huntNovelty);
    expect(llm.toolRequests, isEmpty);
    // Without a model, the rest is a search of the lines.
    final offline = await ChessAgent().route('можно ли тут что-то пожертвовать?', ctx);
    expect(offline.tool, AgentTool.findLines);
    expect(offline.byModel, isFalse);
  });

  test('the model picks the tool by function calling; the tools fit the position', () async {
    final llm = FakeToolLlm(calls: [const LlmToolCall('compare_plans', {})]);
    final route = await ChessAgent(router: llm).route('куда тут направить игру белым?', ctx);
    expect(route.tool, AgentTool.comparePlans);
    expect(route.byModel, isTrue);
    expect(route.attempts, 1);
    expect(route.text, 'сравнение планов · выбрала модель');
    final asked = llm.toolRequests.single;
    expect(asked.user, contains('Запрос: «куда тут направить игру белым?»'));
    expect(asked.user, contains('Дебют: C50 Джуоко пиано.'));
    expect(asked.user, contains('Возможные ходы: '));
    expect(asked.user, contains('O-O'));
    // An opening position: novelties yes; no masters token, no game: no.
    expect(asked.tools.map((t) => t.name), ['find_lines', 'why_not', 'compare_plans', 'hunt_novelty']);
    expect(asked.tools[1].parameters!['required'], ['move']);
  });

  test('guardrail: an impossible move goes back to the model, which corrects itself', () async {
    final llm = FakeToolLlm(
      calls: [
        const LlmToolCall('why_not', {'move': 'Bxh7+'}),
        const LlmToolCall('why_not', {'move': 'Bxf7+'}),
      ],
    );
    final route = await ChessAgent(router: llm).route('можно ли пожертвовать слона?', ctx);
    expect(route.tool, AgentTool.whyNot);
    expect(route.move, 'c4f7');
    expect(route.attempts, 2);
    expect(route.text, 'опровержение хода · выбрала модель со второй попытки');
    final retry = llm.toolRequests[1].turns.single;
    expect(retry.call.args['move'], 'Bxh7+');
    expect(retry.response['error'], startsWith('Хода «Bxh7+» в этой позиции нет. Возможные ходы: '));
    expect(retry.response['error'], contains('Bxf7+'));
  });

  test('guardrail: twice wrong, or a tool that is not offered, falls back to the search of lines', () async {
    final llm = FakeToolLlm(
      calls: [
        const LlmToolCall('masters_games', {}),
        const LlmToolCall('why_not', {'move': 'Qh5xf7'}),
      ],
    );
    final route = await ChessAgent(router: llm).route('что посоветуешь?', ctx);
    expect(route.tool, AgentTool.findLines);
    expect(route.byModel, isFalse);
    expect(route.note, startsWith('Выбор модели не прошёл проверку: Хода «Qh5xf7» в этой позиции нет.'));
    expect(llm.toolRequests[1].turns.single.response['error'], startsWith('Инструмента «masters_games» здесь нет.'));

    // Novelties only in the opening.
    const late = AgentContext(fen: 'r4rk1/pp3ppp/2n5/3q4/3P4/5N2/P4PPP/R2Q1RK1 w - - 0 21');
    final (r, error) = ChessAgent.check(const LlmToolCall('hunt_novelty', {}), late, AgentTool.values, 1);
    expect(r, isNull);
    expect(error, 'Новинки ищут в дебюте, а здесь уже 21-й ход.');
    expect(late.tools, isNot(contains(AgentTool.huntNovelty)));

    final broken = FakeToolLlm()..toolError = const LlmException(LlmErrorKind.network, 'Нет подключения к интернету');
    final offline = await ChessAgent(router: broken).route('что посоветуешь?', ctx);
    expect(offline.tool, AgentTool.findLines);
    expect(offline.note, 'Модель не выбрала инструмент: Нет подключения к интернету');
  });

  group('answer', () {
    final facts = AgentFacts(
      tool: AgentTool.whyNot,
      json: {
        'move': '4. Bxf7+',
        'verdict': 'losing',
        'loss_cp': 230,
        'best': '4. O-O Nf6 5. d3',
        'refutation': '4... Kxf7 5. Ng5+ Kg8 6. Qf3 Qe7',
      },
    );

    test('a checked answer is kept', () async {
      final llm = FakeToolLlm(
        texts: ['Нет: после 4. Bxf7+ Kxf7 5. Ng5+ Kg8 атака белых иссякает, и они просто без фигуры. Лучше 4. O-O.'],
      );
      final a = (await ChessAgent(writer: llm).answer('почему нельзя Bxf7?', evansFen, facts))!;
      expect(a.text, startsWith('Нет: после 4. Bxf7+'));
      expect(a.rewritten, isFalse);
      expect(llm.textRequests.single, contains('"refutation":"4... Kxf7 5. Ng5+ Kg8 6. Qf3 Qe7"'));
    });

    test('an answer with invented moves is rewritten once, then dropped', () async {
      final llm = FakeToolLlm(
        texts: [
          'Нет: после 4. Bxf7+ Kxf7 5. Qh5+ g6 6. Qxe5 у белых ничего нет.',
          'Нет: после 4. Bxf7+ Kxf7 5. Ng5+ Kg8 белые остаются без фигуры, лучше 4. O-O.',
        ],
      );
      final a = (await ChessAgent(writer: llm).answer('почему нельзя Bxf7?', evansFen, facts))!;
      expect(a.rewritten, isTrue);
      expect(a.text, contains('Ng5+'));
      expect(llm.textRequests[1], contains('Он не прошёл проверку: ходов Qh5, Qxe5 нет в данных инструмента'));

      final stubborn = FakeToolLlm(texts: ['После 4. Bxf7+ Kxf7 5. Qh5+ всё хорошо.', '4. Bxf7+ Kxf7 5. Qh5+!']);
      final b = (await ChessAgent(writer: stubborn).answer('почему нельзя Bxf7?', evansFen, facts))!;
      expect(b.text, isNull);
      expect(b.issues, isNotEmpty);
    });

    test('wrong move numbers, malformed notation and other languages are caught', () {
      expect(AnswerGuard.issues('После 5... Ng5+ белые проигрывают фигуру, а 4. O-O сильнее.', facts), [
        'ходов 5...Ng5 нет в данных инструмента (или у них другой номер)',
      ]);
      expect(
        AnswerGuard.issues('Ход 4Bxf7 проигрывает фигуру после 5. Ng5+ Kg8 6. Qf3.', facts).first,
        contains('слит'),
      );
      expect(AnswerGuard.issues('No: after 4. Bxf7+ Kxf7 5. Ng5+ White is just a piece down.', facts), [
        'ответ не на русском',
      ]);
    });

    test('no writer, no answer', () async {
      expect(await ChessAgent().answer('почему нельзя Bxf7?', evansFen, facts), isNull);
    });
  });
}
