# 本地 Core 启动脚本
#
# 用途：在演示笔记本上跑 Core（SQLite profile），通过 SSH 隧道连接 VPS 上的 SMail Server。
# 隧道断开时，已同步的邮件仍可读取；发信与同步会返回 503。
#
# 用法：
#   powershell -ExecutionPolicy Bypass -File scripts/dev/local-core.ps1
#
# 前置：
#   * .local-core/core.env 存在（含 SMARTMAIL_NATIVE_SERVER_* 与 SMARTMAIL_TOKEN_SECRET）
#   * SSH 私钥路径由 SMAIL_SSH_KEY 指定，默认 ~/.ssh/smail_demo
#   * VPS 地址由 SMAIL_SERVER_HOST 指定，默认 124.71.82.20

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$envFile = Join-Path $root '.local-core\core.env'
$jar = Join-Path $root 'backend\target\smartmail-backend-0.1.0-SNAPSHOT.jar'
$sshKey = if ($env:SMAIL_SSH_KEY) { $env:SMAIL_SSH_KEY } else { Join-Path $env:USERPROFILE '.ssh\smail_demo' }
$serverHost = if ($env:SMAIL_SERVER_HOST) { $env:SMAIL_SERVER_HOST } else { '124.71.82.20' }

if (-not (Test-Path $envFile)) { throw "missing $envFile" }
if (-not (Test-Path $jar)) { throw "missing $jar，先在 backend 目录执行 mvn -DskipTests package" }
if (-not (Test-Path $sshKey)) { throw "missing ssh key $sshKey" }

$tunnel = Get-NetTCPConnection -LocalPort 8090 -State Listen -ErrorAction SilentlyContinue
if (-not $tunnel) {
    Write-Host "starting ssh tunnel to $serverHost ..."
    Start-Process ssh -WindowStyle Hidden -ArgumentList @(
        '-i', $sshKey, '-o', 'BatchMode=yes', '-o', 'ExitOnForwardFailure=yes',
        '-N', '-L', '8090:127.0.0.1:8090', "root@$serverHost"
    )
    for ($i = 0; $i -lt 20; $i++) {
        Start-Sleep -Milliseconds 500
        if (Get-NetTCPConnection -LocalPort 8090 -State Listen -ErrorAction SilentlyContinue) { break }
    }
    if (-not (Get-NetTCPConnection -LocalPort 8090 -State Listen -ErrorAction SilentlyContinue)) {
        throw 'ssh tunnel failed to bind 8090'
    }
}

Get-Content $envFile | ForEach-Object {
    if ($_ -match '^([A-Z0-9_]+)=(.*)$') { Set-Item -Path "env:$($Matches[1])" -Value $Matches[2] }
}

Write-Host "starting Core on 127.0.0.1:$env:SMARTMAIL_SQLITE_PORT (sqlite profile)"
java -Xms256m -Xmx1024m -jar $jar --spring.profiles.active=sqlite
