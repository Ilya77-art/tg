import 'dart:async';
import 'dart:io';

import 'package:crypto/crypto.dart';
import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;

import '../cancel_token.dart';
import 'qwen_model_catalog.dart';

class DownloadProgress {
  const DownloadProgress(this.received, this.total, {this.verifying = false});
  final int received;
  final int total;
  final bool verifying;
  double get fraction => total <= 0 ? 0 : (received / total).clamp(0.0, 1.0);
}

class ModelDownloadException implements Exception {
  const ModelDownloadException(this.message);
  final String message;
  @override
  String toString() => message;
}

/// Downloads GGUF weights into the app's private storage.
///
/// * resumable: data goes to `<file>.part` and an interrupted download
///   continues with an HTTP `Range` request;
/// * integrity: size and SHA-256 are checked (hashing runs in a background
///   isolate) before the file is renamed to its final name.
class ModelDownloader {
  ModelDownloader({required this.directory, http.Client Function()? clientFactory})
    : _clientFactory = clientFactory ?? http.Client.new;

  /// Resolves the directory that stores models (e.g. application support).
  final Future<Directory> Function() directory;
  final http.Client Function() _clientFactory;

  Future<File> _file(QwenModelSpec spec) async {
    final dir = Directory('${(await directory()).path}/models');
    if (!dir.existsSync()) dir.createSync(recursive: true);
    return File('${dir.path}/${spec.fileName}');
  }

  /// Path of a fully downloaded and verified model, or `null`.
  Future<String?> installedPath(QwenModelSpec spec) async {
    final f = await _file(spec);
    if (!f.existsSync()) return null;
    if (f.lengthSync() != spec.sizeBytes) return null;
    return f.path;
  }

  Future<int> partialBytes(QwenModelSpec spec) async {
    final part = File('${(await _file(spec)).path}.part');
    return part.existsSync() ? part.lengthSync() : 0;
  }

  /// Deletes weights of models that are no longer in the catalog (left over
  /// from older versions of the app); returns the names of deleted files.
  Future<List<String>> removeOrphans() async {
    final dir = Directory('${(await directory()).path}/models');
    if (!dir.existsSync()) return const [];
    final known = {
      for (final s in QwenModelSpec.values) ...[s.fileName, '${s.fileName}.part'],
    };
    final removed = <String>[];
    for (final f in dir.listSync().whereType<File>()) {
      final name = f.uri.pathSegments.last;
      if (!name.endsWith('.gguf') && !name.endsWith('.gguf.part')) continue;
      if (known.contains(name)) continue;
      f.deleteSync();
      removed.add(name);
    }
    return removed;
  }

  Future<void> delete(QwenModelSpec spec) async {
    final f = await _file(spec);
    for (final x in [f, File('${f.path}.part')]) {
      if (x.existsSync()) x.deleteSync();
    }
  }

  /// Downloads [spec]; returns the final path.
  Future<String> download(
    QwenModelSpec spec, {
    void Function(DownloadProgress)? onProgress,
    CancelToken? cancel,
    bool verifyHash = true,
  }) async {
    final existing = await installedPath(spec);
    if (existing != null) return existing;

    final target = await _file(spec);
    final part = File('${target.path}.part');
    var offset = part.existsSync() ? part.lengthSync() : 0;
    if (offset > spec.sizeBytes) {
      part.deleteSync();
      offset = 0;
    }

    final client = _clientFactory();
    IOSink? sink;
    try {
      if (offset < spec.sizeBytes) {
        final req = http.Request('GET', spec.downloadUri);
        if (offset > 0) req.headers['Range'] = 'bytes=$offset-';
        final res = await client.send(req).timeout(const Duration(seconds: 30));
        if (res.statusCode == 200 && offset > 0) {
          // Server ignored Range: restart from scratch.
          offset = 0;
        } else if (res.statusCode != 200 && res.statusCode != 206) {
          throw ModelDownloadException('Сервер вернул код ${res.statusCode}');
        }
        sink = part.openWrite(mode: offset > 0 ? FileMode.append : FileMode.write);
        var received = offset;
        final done = Completer<void>();
        // The subscription exists before the cancel callback: a pause pressed
        // while the request was pending fires the callback at once.
        final sub = res.stream
            .timeout(const Duration(seconds: 60))
            .listen(
              (chunk) {
                sink!.add(chunk);
                received += chunk.length;
                onProgress?.call(DownloadProgress(received, spec.sizeBytes));
              },
              onError: (Object e) {
                if (!done.isCompleted) {
                  done.completeError(
                    ModelDownloadException(e is TimeoutException ? 'Соединение прервано (таймаут)' : 'Ошибка сети: $e'),
                  );
                }
              },
              onDone: () {
                if (!done.isCompleted) done.complete();
              },
              cancelOnError: true,
            );
        cancel?.onCancel(() {
          sub.cancel();
          if (!done.isCompleted) {
            done.completeError(const ModelDownloadException('Загрузка отменена'));
          }
        });
        await done.future;
        await sink.flush();
        await sink.close();
        sink = null;
      }

      final size = part.lengthSync();
      if (size != spec.sizeBytes) {
        throw ModelDownloadException(
          'Файл загружен не полностью ($size из ${spec.sizeBytes} байт). Повторите — загрузка продолжится.',
        );
      }
      if (verifyHash) {
        onProgress?.call(DownloadProgress(size, spec.sizeBytes, verifying: true));
        final digest = await compute(_sha256OfFile, part.path);
        if (digest != spec.sha256) {
          part.deleteSync();
          throw const ModelDownloadException('Контрольная сумма не совпала, файл удалён. Повторите загрузку.');
        }
      }
      part.renameSync(target.path);
      return target.path;
    } on SocketException {
      throw const ModelDownloadException('Нет подключения к интернету');
    } on TimeoutException {
      throw const ModelDownloadException('Сервер не ответил вовремя');
    } finally {
      await sink?.close();
      client.close();
    }
  }
}

Future<String> _sha256OfFile(String path) async {
  final digest = await sha256.bind(File(path).openRead()).first;
  return digest.toString();
}
