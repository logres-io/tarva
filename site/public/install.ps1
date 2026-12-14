# Seroni CLI installer for Windows — https://seroni.logres.io
# Usage: irm https://seroni.logres.io/install.ps1 | iex
$ErrorActionPreference = "Stop"

$Repo = "logres-io/seroni"
$Version = if ($env:SERONI_VERSION) { $env:SERONI_VERSION } else { "latest" }
$Archive = "seroni_windows_amd64.zip"

$BaseUrl = if ($Version -eq "latest") {
  "https://github.com/$Repo/releases/latest/download"
} else {
  "https://github.com/$Repo/releases/download/$Version"
}

$InstallDir = if ($env:SERONI_INSTALL_DIR) {
  $env:SERONI_INSTALL_DIR
} else {
  Join-Path $env:LOCALAPPDATA "Programs\Seroni\bin"
}

$TmpDir = Join-Path ([System.IO.Path]::GetTempPath()) ("seroni-install-" + [System.Guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Force -Path $TmpDir | Out-Null

try {
  $ZipPath = Join-Path $TmpDir $Archive
  $ChecksumPath = Join-Path $TmpDir "checksums.txt"

  Write-Host "Downloading seroni (windows/amd64) from $BaseUrl/$Archive..."
  Invoke-WebRequest -Uri "$BaseUrl/$Archive" -OutFile $ZipPath
  Invoke-WebRequest -Uri "$BaseUrl/checksums.txt" -OutFile $ChecksumPath

  $ExpectedLine = Select-String -Path $ChecksumPath -Pattern "\b$([regex]::Escape($Archive))$" | Select-Object -First 1
  if ($ExpectedLine) {
    $Expected = ($ExpectedLine.Line -split "\s+")[0].ToLowerInvariant()
    $Actual = (Get-FileHash -Algorithm SHA256 -Path $ZipPath).Hash.ToLowerInvariant()
    if ($Actual -ne $Expected) {
      throw "Checksum mismatch for $Archive (expected $Expected, got $Actual)"
    }
    Write-Host "Verified SHA-256 checksum."
  }

  Expand-Archive -Path $ZipPath -DestinationPath $TmpDir -Force
  New-Item -ItemType Directory -Force -Path $InstallDir | Out-Null
  Copy-Item -Path (Join-Path $TmpDir "seroni.exe") -Destination (Join-Path $InstallDir "seroni.exe") -Force

  $UserPath = [Environment]::GetEnvironmentVariable("Path", "User")
  if ($UserPath -notlike "*$InstallDir*") {
    [Environment]::SetEnvironmentVariable("Path", "$UserPath;$InstallDir", "User")
    Write-Host "Added $InstallDir to your user PATH (restart your terminal to pick it up)."
  }

  Write-Host "`nInstalled seroni to $(Join-Path $InstallDir 'seroni.exe')"
  & (Join-Path $InstallDir "seroni.exe") version
} finally {
  Remove-Item -Recurse -Force $TmpDir -ErrorAction SilentlyContinue
}
