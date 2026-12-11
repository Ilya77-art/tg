/// Quantized instruct models that run on-device through llama.cpp.
///
/// Every entry was run on the same real end-to-end checks (Stockfish lines,
/// ranking and search planning in Russian); see the README for the results.
enum QwenModelSpec {
  qwen3_4b(
    title: 'Qwen3-4B-Instruct-2507',
    subtitle: 'Q4_K_M · ≈2.5 ГБ · лучшее понимание запросов, телефон с 6+ ГБ ОЗУ',
    repo: 'unsloth/Qwen3-4B-Instruct-2507-GGUF',
    fileName: 'Qwen3-4B-Instruct-2507-Q4_K_M.gguf',
    sizeBytes: 2497281120,
    sha256: '3605803b982cb64aead44f6c1b2ae36e3acdb41d8e46c8a94c6533bc4c67e597',
    minRamGb: 6,
  ),
  gemma3_4b(
    title: 'Gemma 3 4B',
    subtitle: 'Q4_K_M · ≈2.5 ГБ · телефон с 6+ ГБ ОЗУ, лицензия Gemma',
    repo: 'ggml-org/gemma-3-4b-it-GGUF',
    fileName: 'gemma-3-4b-it-Q4_K_M.gguf',
    sizeBytes: 2489757856,
    sha256: '882e8d2db44dc554fb0ea5077cb7e4bc49e7342a1f0da57901c0802ea21a0863',
    minRamGb: 6,
  ),
  qwen3b(
    title: 'Qwen2.5-3B-Instruct',
    subtitle: 'Q4_K_M · ≈2.1 ГБ · телефон с 6+ ГБ ОЗУ',
    repo: 'Qwen/Qwen2.5-3B-Instruct-GGUF',
    fileName: 'qwen2.5-3b-instruct-q4_k_m.gguf',
    sizeBytes: 2104932768,
    sha256: '626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d',
    minRamGb: 6,
  ),
  qwen3_17b(
    title: 'Qwen3-1.7B',
    subtitle: 'Q4_K_M · ≈1.1 ГБ · быстрее, для телефонов с 4 ГБ ОЗУ',
    repo: 'unsloth/Qwen3-1.7B-GGUF',
    fileName: 'Qwen3-1.7B-Q4_K_M.gguf',
    sizeBytes: 1107409472,
    sha256: 'b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897',
    minRamGb: 4,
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

  /// SHA-256 of the GGUF file (Hugging Face LFS object id).
  final String sha256;
  final int minRamGb;

  Uri get downloadUri => Uri.parse('https://huggingface.co/$repo/resolve/main/$fileName');

  String get sizeLabel => '${(sizeBytes / (1024 * 1024 * 1024)).toStringAsFixed(2)} ГБ';

  /// Finds a spec by its enum name (for settings and tests).
  static QwenModelSpec? byName(String? name) => values.where((v) => v.name == name).firstOrNull;
}
