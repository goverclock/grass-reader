param([string]$Output = (Join-Path $PSScriptRoot '..\outputs\grass-windows.exe'))

$ErrorActionPreference = 'Stop'
$framework = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319'
$compiler = Join-Path $framework 'csc.exe'
$outputPath = [IO.Path]::GetFullPath($Output)
New-Item -ItemType Directory -Force -Path (Split-Path $outputPath) | Out-Null
$references = @(
    'System.dll', 'System.Core.dll', 'System.Drawing.dll', 'System.Windows.Forms.dll',
    'System.Security.dll', 'System.Web.Extensions.dll', 'System.Xml.dll', 'System.Xml.Linq.dll',
    'WPF\WindowsBase.dll', 'WPF\PresentationCore.dll', 'System.Xaml.dll'
) | ForEach-Object { '/reference:' + (Join-Path $framework $_) }
$sources = @('Api.cs', 'Library.cs', 'Desktop.cs', 'WebP.cs') | ForEach-Object { Join-Path $PSScriptRoot $_ }
$resources = @(
    '/resource:' + (Join-Path $PSScriptRoot 'vendor\dwebp.exe') + ',grass.dwebp'
    '/resource:' + (Join-Path $PSScriptRoot 'vendor\libwebp-COPYING') + ',grass.libwebp.COPYING'
    '/resource:' + (Join-Path $PSScriptRoot 'vendor\libwebp-PATENTS') + ',grass.libwebp.PATENTS'
)
& $compiler /nologo /target:winexe /platform:x64 /langversion:5 /codepage:65001 /optimize+ "/out:$outputPath" @references @resources @sources
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Get-FileHash -LiteralPath $outputPath -Algorithm SHA256
