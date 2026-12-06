# Run on x64 Windows with the same CPython minor version as the embedded bundle.
$ErrorActionPreference = 'Stop'
$version = '3.14.10'
$sha256 = '90905E64A840557D8C1BC4F5B74DB3D7EE85E3FFB217611CAC1C7813ACEA4159'
$source = "https://www.python.org/ftp/python/$version/python-$version-embed-amd64.zip"
$repo = Split-Path $PSScriptRoot -Parent
$dest = Join-Path $PSScriptRoot 'runtime/langgraph'
$bundle = Join-Path ([System.IO.Path]::GetTempPath()) ("aibot-python-" + [Guid]::NewGuid().ToString('N') + ".zip")
try {
    if (Test-Path $dest) { Remove-Item $dest -Recurse -Force }
    New-Item -ItemType Directory -Path $dest -Force | Out-Null
    Invoke-WebRequest -Uri $source -OutFile $bundle
    $actual = (Get-FileHash $bundle -Algorithm SHA256).Hash
    if ($actual -cne $sha256) { throw '不匹配的 CPython 供应链校验值' }
    Expand-Archive -LiteralPath $bundle -DestinationPath $dest
    $pth = @('python314.zip', '.', 'site-packages')
    Set-Content -LiteralPath (Join-Path $dest 'python314._pth') -Value $pth -Encoding ascii
    $site = Join-Path $dest 'site-packages'
    $lock = Join-Path $PSScriptRoot 'runtime-requirements.lock'
    python -c "import struct, sys; assert sys.version_info[:2] == (3,14) and sys.platform == 'win32' and struct.calcsize('P') == 8"
    if ($LASTEXITCODE -ne 0) { throw '构建端必须是 Windows x64 Python 3.14' }
    python -m pip --isolated install --disable-pip-version-check --index-url https://pypi.org/simple --only-binary=:all: --require-hashes --no-compile --target $site -r $lock
    if ($LASTEXITCODE -ne 0) { throw '无法安装固定哈希的运行时依赖' }
    Copy-Item (Join-Path $repo 'aibot-runtime/app.py') $dest
    Copy-Item (Join-Path $PSScriptRoot 'runtime-launcher.py') $dest
    Copy-Item $lock $dest
    $report = [ordered]@{ pythonVersion = $version; pythonSha256 = $sha256; wheelsLockSha256 = (Get-FileHash $lock -Algorithm SHA256).Hash }
    $report | ConvertTo-Json -Compress | Set-Content (Join-Path $dest 'manifest.json') -Encoding ascii

    # Check exactly the embedded interpreter and vendored imports, without user PYTHONPATH.
    Push-Location $dest
    try {
        & (Join-Path $dest 'python.exe') -I -B -c "import app, langgraph, uvicorn; assert app.graph is not None"
        if ($LASTEXITCODE -ne 0) { throw '内置 Python 无法加载 LangGraph 应用' }
    } finally { Pop-Location }
} finally {
    if (Test-Path $bundle) { Remove-Item -LiteralPath $bundle -Force }
}
