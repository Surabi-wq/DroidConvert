$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.Drawing
$directory = Join-Path $PSScriptRoot "DroidConvert.Desktop/assets"
New-Item -ItemType Directory -Force -Path $directory | Out-Null
$bitmap = New-Object System.Drawing.Bitmap 256,256
$graphics = [System.Drawing.Graphics]::FromImage($bitmap)
$graphics.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
$graphics.Clear([System.Drawing.Color]::Transparent)
$rect = New-Object System.Drawing.Rectangle 8,8,240,240
$brush = New-Object System.Drawing.Drawing2D.LinearGradientBrush($rect,[System.Drawing.Color]::FromArgb(30,90,170),[System.Drawing.Color]::FromArgb(80,165,255),45)
$path = New-Object System.Drawing.Drawing2D.GraphicsPath
$path.AddArc(8,8,64,64,180,90); $path.AddArc(184,8,64,64,270,90); $path.AddArc(184,184,64,64,0,90); $path.AddArc(8,184,64,64,90,90); $path.CloseFigure()
$graphics.FillPath($brush,$path)
$font = New-Object System.Drawing.Font("Segoe UI",82,[System.Drawing.FontStyle]::Bold,[System.Drawing.GraphicsUnit]::Pixel)
$format = New-Object System.Drawing.StringFormat
$format.Alignment = [System.Drawing.StringAlignment]::Center
$format.LineAlignment = [System.Drawing.StringAlignment]::Center
$graphics.DrawString("DC",$font,[System.Drawing.Brushes]::White,(New-Object System.Drawing.RectangleF 8,8,240,240),$format)
$handle = $bitmap.GetHicon()
$icon = [System.Drawing.Icon]::FromHandle($handle)
$stream = [System.IO.File]::Create((Join-Path $directory "droidconvert.ico"))
$icon.Save($stream)
$stream.Dispose(); $icon.Dispose(); $graphics.Dispose(); $bitmap.Dispose(); $brush.Dispose(); $path.Dispose(); $font.Dispose(); $format.Dispose()
