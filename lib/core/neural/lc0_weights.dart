import 'dart:io' show gzip;
import 'dart:math' as math;
import 'dart:typed_data';

/// A convolution (or the 1×1 one of a head) with its batch norm folded in:
/// `out[o] = bias[o] + Σ weights[o][c][k] · in[c]`.
class Lc0Conv {
  Lc0Conv({required this.weights, required this.biases, required this.inputs, required this.kernel});

  /// `[outputs][inputs][kernel·kernel]`.
  final Float32List weights;
  final Float32List biases;
  final int inputs;

  /// 1 or 3.
  final int kernel;

  int get outputs => biases.length;
}

/// Squeeze-and-excitation of a residual block.
class Lc0Se {
  const Lc0Se({required this.w1, required this.b1, required this.w2, required this.b2});
  final Float32List w1;
  final Float32List b1;
  final Float32List w2;
  final Float32List b2;
  int get size => b1.length;
}

class Lc0Residual {
  const Lc0Residual(this.conv1, this.conv2, this.se);
  final Lc0Conv conv1;
  final Lc0Conv conv2;
  final Lc0Se? se;
}

/// What the weights file says about the network.
enum Lc0Policy { classical, convolution }

/// The weights of a residual (optionally SE) Leela network — the kind Maia
/// and the small Leela nets are: classical 112-plane input, a classical or
/// convolutional policy head, a WDL or classical value head. Transformer
/// ("attention body") networks are refused.
class Lc0Weights {
  Lc0Weights._({
    required this.input,
    required this.residual,
    required this.policyFormat,
    required this.policy1,
    required this.policy,
    required this.ipPolW,
    required this.ipPolB,
    required this.value,
    required this.ip1ValW,
    required this.ip1ValB,
    required this.ip2ValW,
    required this.ip2ValB,
    required this.wdl,
  });

  final Lc0Conv input;
  final List<Lc0Residual> residual;
  final Lc0Policy policyFormat;
  final Lc0Conv? policy1;
  final Lc0Conv policy;
  final Float32List? ipPolW;
  final Float32List? ipPolB;
  final Lc0Conv value;
  final Float32List ip1ValW;
  final Float32List ip1ValB;
  final Float32List ip2ValW;
  final Float32List ip2ValB;

  /// The value head gives win/draw/loss rather than one number.
  final bool wdl;

  int get channels => input.outputs;
  int get blocks => residual.length;

  /// «6×64, SE»
  String get shape => '$blocks×$channels${residual.any((r) => r.se != null) ? ', SE' : ''}';

  /// Reads a `.pb.gz` (or plain `.pb`) weights file.
  static Lc0Weights parse(Uint8List bytes) {
    final raw = bytes.length > 2 && bytes[0] == 0x1f && bytes[1] == 0x8b
        ? Uint8List.fromList(gzip.decode(bytes))
        : bytes;
    final net = _Message(raw);
    final format = net.message(4);
    final nf = format?.message(2);
    final inputFormat = nf?.varint(1) ?? 1;
    final network = nf?.varint(3) ?? 1;
    final policyFormat = nf?.varint(4) ?? 1;
    final valueFormat = nf?.varint(5) ?? 1;
    final activation = nf?.varint(7) ?? 0;
    if (inputFormat != 1) {
      throw FormatException('Формат входа $inputFormat не поддерживается (нужен классический 112 плоскостей)');
    }
    if (network != 1 && network != 2 && network != 3 && network != 4) {
      throw FormatException('Сеть типа $network (трансформер) не поддерживается');
    }
    if (policyFormat != 1 && policyFormat != 2) throw FormatException('Голова политики $policyFormat не поддерживается');
    if (activation != 0) throw const FormatException('Поддерживается только ReLU');
    final w = net.message(10);
    if (w == null) throw const FormatException('В файле нет весов');

    final input = _conv(w.message(1)!, inputs: 112);
    final channels = input.outputs;
    final residual = [
      for (final r in w.messages(2))
        Lc0Residual(
          _conv(r.message(1)!, inputs: channels),
          _conv(r.message(2)!, inputs: channels),
          r.message(3) == null ? null : _se(r.message(3)!),
        ),
    ];
    final conv = policyFormat == 2;
    final policy1 = conv ? _conv(w.message(11)!, inputs: channels) : null;
    final policy = _conv(w.message(3)!, inputs: policy1?.outputs ?? channels);
    final value = _conv(w.message(6)!, inputs: channels);
    return Lc0Weights._(
      input: input,
      residual: residual,
      policyFormat: conv ? Lc0Policy.convolution : Lc0Policy.classical,
      policy1: policy1,
      policy: policy,
      ipPolW: conv ? null : _layer(w.message(4)),
      ipPolB: conv ? null : _layer(w.message(5)),
      value: value,
      ip1ValW: _layer(w.message(7)),
      ip1ValB: _layer(w.message(8)),
      ip2ValW: _layer(w.message(9)),
      ip2ValB: _layer(w.message(10)),
      wdl: valueFormat == 2,
    );
  }

  static Lc0Se _se(_Message m) =>
      Lc0Se(w1: _layer(m.message(1)), b1: _layer(m.message(2)), w2: _layer(m.message(3)), b2: _layer(m.message(4)));

  /// The folding lc0 does on load: variance to scale, the conv bias into
  /// the mean, then scale and shift into the weights and bias.
  static Lc0Conv _conv(_Message m, {required int inputs}) {
    final weights = _layer(m.message(1));
    var biases = _layer(m.message(2));
    final means = _layer(m.message(3));
    final variances = _layer(m.message(4));
    var gammas = _layer(m.message(5));
    var betas = _layer(m.message(6));
    final outputs = means.isNotEmpty ? means.length : biases.length;
    if (outputs == 0) throw const FormatException('Пустой слой свёртки');
    if (biases.isEmpty) biases = Float32List(outputs);
    if (means.isNotEmpty) {
      if (gammas.isEmpty) gammas = Float32List(outputs)..fillRange(0, outputs, 1);
      if (betas.isEmpty) betas = Float32List(outputs);
      final per = weights.length ~/ outputs;
      for (var o = 0; o < outputs; o++) {
        final g = gammas[o] / math.sqrt(variances[o] + 1e-5);
        final mean = means[o] - biases[o];
        for (var i = 0; i < per; i++) {
          weights[o * per + i] *= g;
        }
        biases[o] = -g * mean + betas[o];
      }
    }
    final per = weights.length ~/ outputs;
    final kernel = per == inputs ? 1 : (per == inputs * 9 ? 3 : 0);
    if (kernel == 0) throw FormatException('Свёртка $outputs×$per не сходится с $inputs входами');
    return Lc0Conv(weights: weights, biases: biases, inputs: inputs, kernel: kernel);
  }

  /// A Layer: LINEAR16 between min and max (the usual), or 16/32-bit floats.
  static Float32List _layer(_Message? m) {
    if (m == null) return Float32List(0);
    final params = m.bytes(3);
    if (params == null || params.isEmpty) return Float32List(0);
    final encoding = m.varint(4) ?? 1;
    final data = ByteData.sublistView(params);
    switch (encoding) {
      case 4:
        final out = Float32List(params.length ~/ 4);
        for (var i = 0; i < out.length; i++) {
          out[i] = data.getFloat32(i * 4, Endian.little);
        }
        return out;
      case 2:
      case 3:
        final out = Float32List(params.length ~/ 2);
        for (var i = 0; i < out.length; i++) {
          final h = data.getUint16(i * 2, Endian.little);
          out[i] = encoding == 2 ? _half(h) : _bfloat(h);
        }
        return out;
      default:
        final lo = m.float(1) ?? 0, hi = m.float(2) ?? 0;
        final out = Float32List(params.length ~/ 2);
        final scale = (hi - lo) / 65535;
        for (var i = 0; i < out.length; i++) {
          out[i] = lo + data.getUint16(i * 2, Endian.little) * scale;
        }
        return out;
    }
  }

  static double _bfloat(int h) {
    final b = ByteData(4)..setUint32(0, h << 16, Endian.little);
    return b.getFloat32(0, Endian.little);
  }

  static double _half(int h) {
    final sign = (h >> 15) & 1 == 1 ? -1.0 : 1.0;
    final exp = (h >> 10) & 0x1f;
    final frac = h & 0x3ff;
    if (exp == 0) return sign * frac * math.pow(2, -24);
    if (exp == 31) return frac == 0 ? sign * double.infinity : double.nan;
    return sign * (1 + frac / 1024) * math.pow(2, exp - 15);
  }
}

/// Protobuf wire format, just enough to read a weights file.
class _Message {
  _Message(Uint8List bytes) {
    var i = 0;
    int varint() {
      var r = 0, s = 0;
      while (true) {
        final c = bytes[i++];
        r |= (c & 0x7f) << s;
        s += 7;
        if (c < 0x80) return r;
      }
    }

    while (i < bytes.length) {
      final key = varint();
      final field = key >> 3, type = key & 7;
      switch (type) {
        case 0:
          (_fields[field] ??= []).add(varint());
        case 1:
          (_fields[field] ??= []).add(Uint8List.sublistView(bytes, i, i + 8));
          i += 8;
        case 2:
          final n = varint();
          (_fields[field] ??= []).add(Uint8List.sublistView(bytes, i, i + n));
          i += n;
        case 5:
          (_fields[field] ??= []).add(Uint8List.sublistView(bytes, i, i + 4));
          i += 4;
        default:
          throw FormatException('Повреждённый файл весов (тип поля $type)');
      }
    }
  }

  final _fields = <int, List<Object>>{};

  int? varint(int f) => _fields[f]?.last as int?;
  Uint8List? bytes(int f) => _fields[f]?.last as Uint8List?;
  double? float(int f) {
    final b = bytes(f);
    return b == null || b.length != 4 ? null : ByteData.sublistView(b).getFloat32(0, Endian.little);
  }

  _Message? message(int f) {
    final b = bytes(f);
    return b == null ? null : _Message(b);
  }

  List<_Message> messages(int f) => [for (final b in _fields[f] ?? const <Object>[]) _Message(b as Uint8List)];
}
