/// Cooperative cancellation for long-running operations.
class CancelToken {
  bool _cancelled = false;
  final _callbacks = <void Function()>[];

  bool get isCancelled => _cancelled;

  void cancel() {
    if (_cancelled) return;
    _cancelled = true;
    for (final cb in List.of(_callbacks)) {
      cb();
    }
    _callbacks.clear();
  }

  void onCancel(void Function() cb) {
    if (_cancelled) {
      cb();
    } else {
      _callbacks.add(cb);
    }
  }
}
