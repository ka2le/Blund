# Generate SVG and PNG previews from the Android launcher resources.
# The 72dp crop and rounded mask reproduce the supplied G1 presentation.
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$androidNamespace = 'http://schemas.android.com/apk/res/android'
$culture = [Globalization.CultureInfo]::InvariantCulture
$resRoot = Join-Path $PSScriptRoot '../app/src/main/res'
[xml]$vector = Get-Content -LiteralPath (Join-Path $resRoot 'drawable/ic_blund_foreground.xml')
[xml]$backgroundVector = Get-Content -LiteralPath (Join-Path $resRoot 'drawable/ic_blund_background.xml')
[xml]$colors = Get-Content -LiteralPath (Join-Path $resRoot 'values/colors.xml')
$palette = @{}
foreach ($color in $colors.resources.color) { $palette[$color.name] = $color.InnerText }
function Resolve-Color([string]$value) {
    if ($value.StartsWith('@color/')) {
        $key = $value.Substring(7)
        if (-not $palette.ContainsKey($key)) { throw "Missing color: $key" }
        return $palette[$key]
    }
    return $value
}
$gradient = $backgroundVector.SelectSingleNode('//*[local-name()="gradient"]')
$top = Resolve-Color ($gradient.GetAttribute('startColor', $androidNamespace))
$bottom = Resolve-Color ($gradient.GetAttribute('endColor', $androidNamespace))
$startY = [single]::Parse($gradient.GetAttribute('startY', $androidNamespace), $culture)
$endY = [single]::Parse($gradient.GetAttribute('endY', $androidNamespace), $culture)
$bitmap = [System.Drawing.Bitmap]::new(1024, 1024)
$graphics = [System.Drawing.Graphics]::FromImage($bitmap)
$graphics.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
$graphics.ScaleTransform(1024 / 72, 1024 / 72)
$graphics.TranslateTransform(-18, -18)
$mask = [System.Drawing.Drawing2D.GraphicsPath]::new()
$diameter = [single]32.625
foreach ($arc in @(@(18,18,180), @(57.375,18,270), @(57.375,57.375,0), @(18,57.375,90))) {
    $mask.AddArc($arc[0], $arc[1], $diameter, $diameter, $arc[2], 90)
}
$mask.CloseFigure()
$brush = [System.Drawing.Drawing2D.LinearGradientBrush]::new(
    [System.Drawing.PointF]::new(54, $startY), [System.Drawing.PointF]::new(54, $endY),
    [System.Drawing.ColorTranslator]::FromHtml($top), [System.Drawing.ColorTranslator]::FromHtml($bottom))
$graphics.FillPath($brush, $mask)
$svgPaths = [Collections.Generic.List[string]]::new()
try {
    foreach ($path in $vector.vector.path) {
        $data = $path.GetAttribute('pathData', $androidNamespace)
        $color = Resolve-Color ($path.GetAttribute('strokeColor', $androidNamespace))
        $width = $path.GetAttribute('strokeWidth', $androidNamespace)
        if ($data -cmatch '[A-BD-KN-Za-z]') { throw "Unsupported preview path command: $data" }
        $shape = [System.Drawing.Drawing2D.GraphicsPath]::new()
        $pen = [System.Drawing.Pen]::new([System.Drawing.ColorTranslator]::FromHtml($color), [single]::Parse($width, $culture))
        $pen.StartCap = $pen.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
        $pen.LineJoin = [System.Drawing.Drawing2D.LineJoin]::Round
        try {
            $point = [System.Drawing.PointF]::new(0, 0)
            foreach ($command in [regex]::Matches($data, '([MLC])([^MLC]*)')) {
                $numbers = @([regex]::Matches($command.Groups[2].Value, '-?\d+(?:\.\d+)?') |
                    ForEach-Object { [single]::Parse($_.Value, $culture) })
                switch ($command.Groups[1].Value) {
                    'M' {
                        if ($numbers.Count -ne 2) { throw "Invalid move: $data" }
                        $shape.StartFigure()
                        $point = [System.Drawing.PointF]::new($numbers[0], $numbers[1])
                    }
                    'L' {
                        if ($numbers.Count -ne 2) { throw "Invalid line: $data" }
                        $next = [System.Drawing.PointF]::new($numbers[0], $numbers[1])
                        $shape.AddLine($point, $next)
                        $point = $next
                    }
                    'C' {
                        if ($numbers.Count -ne 6) { throw "Invalid curve: $data" }
                        $next = [System.Drawing.PointF]::new($numbers[4], $numbers[5])
                        $shape.AddBezier($point, [System.Drawing.PointF]::new($numbers[0], $numbers[1]),
                            [System.Drawing.PointF]::new($numbers[2], $numbers[3]), $next)
                        $point = $next
                    }
                }
            }
            $graphics.DrawPath($pen, $shape)
            $svgPaths.Add("  <path d=`"$data`" fill=`"none`" stroke=`"$color`" stroke-width=`"$width`" stroke-linecap=`"round`" stroke-linejoin=`"round`"/>")
        } finally { $shape.Dispose(); $pen.Dispose() }
    }
    $preview = [System.Drawing.Bitmap]::new(512, 512)
    $outputGraphics = [System.Drawing.Graphics]::FromImage($preview)
    try {
        $outputGraphics.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
        $outputGraphics.DrawImage($bitmap, 0, 0, 512, 512)
        $preview.Save((Join-Path $PSScriptRoot 'blund-icon.png'), [System.Drawing.Imaging.ImageFormat]::Png)
    } finally { $outputGraphics.Dispose(); $preview.Dispose() }
    $svg = @"
<svg xmlns="http://www.w3.org/2000/svg" viewBox="18 18 72 72" width="512" height="512">
  <defs><linearGradient id="bg" gradientUnits="userSpaceOnUse" x1="54" y1="$startY" x2="54" y2="$endY">
    <stop stop-color="$top"/><stop offset="1" stop-color="$bottom"/>
  </linearGradient></defs>
  <rect x="18" y="18" width="72" height="72" rx="16.3125" fill="url(#bg)"/>
$($svgPaths -join "`n")
</svg>
"@
    [IO.File]::WriteAllText((Join-Path $PSScriptRoot 'blund-icon.svg'), $svg, [Text.UTF8Encoding]::new($false))
    Write-Output 'Updated design/blund-icon.svg and design/blund-icon.png from Android resources.'
} finally { $brush.Dispose(); $mask.Dispose(); $graphics.Dispose(); $bitmap.Dispose() }
