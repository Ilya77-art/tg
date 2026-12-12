import 'dart:io';

import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/llm/qwen_model_catalog.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('weights of models dropped from the catalog are deleted, others are kept', () async {
    final root = Directory.systemTemp.createTempSync('models_test');
    addTearDown(() => root.deleteSync(recursive: true));
    final dir = Directory('${root.path}/models')..createSync();
    final keep = [QwenModelSpec.qwen3_4b.fileName, '${QwenModelSpec.gemma3_4b.fileName}.part', 'notes.txt'];
    final drop = ['qwen2.5-1.5b-instruct-q4_k_m.gguf', 'Qwen3-1.7B-Q4_K_M.gguf.part'];
    for (final n in [...keep, ...drop]) {
      File('${dir.path}/$n').writeAsStringSync('x');
    }

    final removed = await ModelDownloader(directory: () async => root).removeOrphans();

    expect(removed.toSet(), drop.toSet());
    expect(dir.listSync().map((f) => f.uri.pathSegments.last).toSet(), keep.toSet());
  });

  test('the catalog offers only the two 4B models, Qwen first', () {
    expect(QwenModelSpec.values, [QwenModelSpec.qwen3_4b, QwenModelSpec.gemma3_4b]);
    expect(QwenModelSpec.byName('qwen3b'), isNull);
  });
}
