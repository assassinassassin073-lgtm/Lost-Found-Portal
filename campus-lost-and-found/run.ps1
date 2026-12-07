$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$outDir = Join-Path $root "out"
New-Item -ItemType Directory -Force -Path $outDir | Out-Null

$javaFiles = Get-ChildItem -Path (Join-Path $root "src") -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& "C:\Program Files\Java\jdk-25\bin\javac.exe" -d $outDir @javaFiles
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "Starting Lost & Found: Smart Item Recovery Portal..."
& "C:\Program Files\Java\jdk-25\bin\java.exe" --enable-native-access=ALL-UNNAMED "-Dapp.root=$root" -cp $outDir app.Main
