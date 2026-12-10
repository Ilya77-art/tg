/// Quantized Qwen2.5 Instruct models that run on-device through llama.cpp.
enum QwenModelSpec {
  qwen15b(
    title: 'Qwen2.5-1.5B-Instruct',
    subtitle: 'Q4_K_M · ≈1.1 ГБ · быстрее, для большинства телефонов',
    repo: 'Qwen/Qwen2.5-1.5B-Instruct-GGUF',
    fileName: 'qwen2.5-1.5b-instruct-q4_k_m.gguf',
    sizeBytes: 1117320736,
    sha256: '6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e',
    minRamGb: 4,
  ),
  qwen3b(
    title: 'Qwen2.5-3B-Instruct',
    subtitle: 'Q4_K_M · ≈2.1 ГБ · точнее, нужен телефон с 6+ ГБ ОЗУ',
    repo: 'Qwen/Qwen2.5-3B-Instruct-GGUF',
    fileName: 'qwen2.5-3b-instruct-q4_k_m.gguf',
    sizeBytes: 2104932768,
    sha256: '626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d',
    minRamGb: 6,
  );

  const QwenModelSpec({
    required this.title,
    required this.subtitle,
    required this.repo,
    required this.fileName,
    required this.sizeBytes,
    required this.sha256,
    required this.minRamGb,
  });

  final String title;
  final String subtitle;
  final String repo;
  final String fileName;
  final int sizeBytes;

  /// SHA-256 of the GGUF file (Hugging Face LFS `x-linked-etag`).
  final String sha256;
  final int minRamGb;

  Uri get downloadUri => Uri.parse('https://huggingface.co/$repo/resolve/main/$fileName');

  String get sizeLabel => '${(sizeBytes / (1024 * 1024 * 1024)).toStringAsFixed(2)} ГБ';
}
