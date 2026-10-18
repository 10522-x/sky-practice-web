Add-Type -AssemblyName System.Drawing

$width = 1920
$height = 1080
$bitmap = New-Object System.Drawing.Bitmap($width, $height)
$graphics = [System.Drawing.Graphics]::FromImage($bitmap)
$graphics.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias

$top = [System.Drawing.Color]::FromArgb(255, 20, 51, 67)
$bottom = [System.Drawing.Color]::FromArgb(255, 105, 157, 155)
$rect = New-Object System.Drawing.Rectangle(0, 0, $width, $height)
$skyBrush = New-Object System.Drawing.Drawing2D.LinearGradientBrush($rect, $top, $bottom, 90)
$graphics.FillRectangle($skyBrush, $rect)

$random = New-Object System.Random(617)
for ($i = 0; $i -lt 85; $i++) {
    $x = $random.Next(0, $width)
    $y = $random.Next(25, 670)
    $radius = $random.Next(1, 4)
    $alpha = $random.Next(70, 190)
    $starBrush = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb($alpha, 235, 247, 240))
    $graphics.FillEllipse($starBrush, $x, $y, $radius, $radius)
    $starBrush.Dispose()
}

function Draw-CloudBand($graphics, $random, $baseY, $alpha, $r, $g, $b, $count, $minSize, $maxSize) {
    for ($i = 0; $i -lt $count; $i++) {
        $size = $random.Next($minSize, $maxSize)
        $x = $random.Next(-120, 1920)
        $y = $baseY + $random.Next(-85, 85)
        $brush = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb($alpha, $r, $g, $b))
        $graphics.FillEllipse($brush, $x, $y, $size * 1.7, $size)
        $graphics.FillEllipse($brush, $x + $size * 0.45, $y - $size * 0.22, $size * 1.1, $size * 0.9)
        $brush.Dispose()
    }
}

Draw-CloudBand $graphics $random 770 105 226 236 229 34 150 320
Draw-CloudBand $graphics $random 900 205 226 234 224 30 190 380

$islandBrush = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(235, 24, 54, 54))
$graphics.FillEllipse($islandBrush, 1120, 665, 520, 230)
$graphics.FillPolygon($islandBrush, @(
    (New-Object System.Drawing.Point(1170, 785)),
    (New-Object System.Drawing.Point(1575, 775)),
    (New-Object System.Drawing.Point(1440, 1010)),
    (New-Object System.Drawing.Point(1280, 970))
))

$glowBrush = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(45, 92, 239, 218))
for ($i = 0; $i -lt 5; $i++) {
    $graphics.FillEllipse($glowBrush, 1260 + $i * 60, 690 + ($i % 2) * 18, 38, 38)
}

$islandBrush.Dispose()
$glowBrush.Dispose()
$skyBrush.Dispose()
$graphics.Dispose()

$output = Join-Path $PSScriptRoot "..\public\assets\sky-background.jpg"
$directory = Split-Path $output -Parent
New-Item -ItemType Directory -Force -Path $directory | Out-Null
$bitmap.Save($output, [System.Drawing.Imaging.ImageFormat]::Jpeg)
$bitmap.Dispose()

$iconSize = 64
$icon = New-Object System.Drawing.Bitmap($iconSize, $iconSize)
$iconGraphics = [System.Drawing.Graphics]::FromImage($icon)
$iconGraphics.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
$iconRect = New-Object System.Drawing.Rectangle(0, 0, $iconSize, $iconSize)
$iconBrush = New-Object System.Drawing.Drawing2D.LinearGradientBrush(
    $iconRect,
    [System.Drawing.Color]::FromArgb(255, 25, 65, 78),
    [System.Drawing.Color]::FromArgb(255, 92, 196, 176),
    45
)
$iconGraphics.FillRectangle($iconBrush, $iconRect)

$linePen = New-Object System.Drawing.Pen([System.Drawing.Color]::FromArgb(245, 243, 250, 247), 5)
$linePen.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
$linePen.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
$iconGraphics.DrawLine($linePen, 23, 17, 23, 44)
$iconGraphics.DrawLine($linePen, 23, 18, 43, 14)
$iconGraphics.DrawLine($linePen, 43, 14, 43, 38)
$iconGraphics.FillEllipse([System.Drawing.Brushes]::White, 13, 39, 14, 10)
$iconGraphics.FillEllipse([System.Drawing.Brushes]::White, 33, 33, 14, 10)

$iconPath = Join-Path $PSScriptRoot "..\public\assets\favicon.png"
$icon.Save($iconPath, [System.Drawing.Imaging.ImageFormat]::Png)
$linePen.Dispose()
$iconBrush.Dispose()
$iconGraphics.Dispose()
$icon.Dispose()

Write-Output $output
Write-Output $iconPath
