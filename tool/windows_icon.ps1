$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$icon = [IO.BinaryWriter]::new([IO.File]::Create((Join-Path $PWD 'windows\runner\resources\app_icon.ico')))
try {
  $sizes = @(16, 24, 32, 48, 64, 128, 256)
  $images = @()
  $offset = 6 + 16 * $sizes.Count
  $icon.Write([uint16]0)
  $icon.Write([uint16]1)
  $icon.Write([uint16]$sizes.Count)
  foreach ($n in $sizes) {
    $bmp = [Drawing.Bitmap]::new($n, $n)
    $g = [Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.TextRenderingHint = [Drawing.Text.TextRenderingHint]::AntiAliasGridFit
    $blue = [Drawing.SolidBrush]::new([Drawing.Color]::FromArgb(36,56,231))
    $g.FillEllipse($blue,0,0,$n,$n)
    $font = [Drawing.Font]::new('Segoe UI Symbol', [single]($n*0.73), [Drawing.GraphicsUnit]::Pixel)
    $fmt = [Drawing.StringFormat]::new()
    $fmt.Alignment = $fmt.LineAlignment = [Drawing.StringAlignment]::Center
    $g.DrawString([string][char]0x265E, $font, [Drawing.Brushes]::White, [Drawing.RectangleF]::new(0,0,$n,$n), $fmt)
    $memory = [IO.MemoryStream]::new()
    $bmp.Save($memory,[Drawing.Imaging.ImageFormat]::Png)
    $bytes = $memory.ToArray()
    $images += ,$bytes
    $icon.Write([byte]($n % 256))
    $icon.Write([byte]($n % 256))
    $icon.Write([uint16]0)
    $icon.Write([uint16]1)
    $icon.Write([uint16]32)
    $icon.Write([uint32]$bytes.Length)
    $icon.Write([uint32]$offset)
    $offset += $bytes.Length
    foreach ($obj in @($g,$bmp,$memory,$font,$fmt,$blue)) { $obj.Dispose() }
  }
  foreach ($bytes in $images) { $icon.Write([byte[]]$bytes) }
} finally { $icon.Dispose() }
