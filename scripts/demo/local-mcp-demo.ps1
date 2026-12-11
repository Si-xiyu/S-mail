# Local Core + cloud Server + dsh MCP demo.
#
# Topology (matches docs/design/arch.svg): Core is a CLIENT component. The cloud
# host only runs SMail Server (SMTP 25, native API bound to 127.0.0.1:8090).
# This script tunnels 8090, starts Core locally with the sqlite profile, creates
# a native mailbox + Agent Key, delivers one real SMTP message, syncs it, then
# asks the local `dsh` agent to read it through the MCP endpoint.
#
# Requires: java, node, dsh, ssh on PATH; SMail Server running on $SshTarget.
#
# Example:
#   powershell -NoProfile -File scripts/demo/local-mcp-demo.ps1 `
#     -SshTarget root@203.0.113.10 -Domain example.com -SmtpHost mail.example.com

param(
    [int]$CorePort = 8280,
    [string]$ExistingCoreUrl = "",
    [string]$CoreJar = (Join-Path $PSScriptRoot "../../backend/target/smartmail-backend-0.1.0-SNAPSHOT.jar"),
    [string]$RunDir = (Join-Path $env:TEMP "smail-mcp-demo"),
    [string]$SshTarget = "root@124.71.82.20",
    [string]$SshKey = (Join-Path $env:USERPROFILE ".ssh/smail_demo"),
    [string]$SshRemoteEnv = "/etc/smail/server.env",
    [string]$Domain = "9178smail.top",
    [string]$SmtpHost = "mail.9178smail.top",
    [int]$SmtpPort = 25,
    [string]$ServerToken = $env:SMARTMAIL_NATIVE_SERVER_TOKEN,
    [string]$Account = "mcp-demo@local.test",
    [string]$Password = "Password123!",
    [switch]$KeepRunning
)

$ErrorActionPreference = "Stop"

function Write-Step($text) { Write-Host "== $text ==" }

function Invoke-Api {
    param([string]$Method, [string]$Path, $Body, [string]$Token)
    $headers = @{}
    if ($Token) { $headers["Authorization"] = "Bearer $Token" }
    $params = @{
        Method      = $Method
        Uri         = "$CoreUrl$Path"
        Headers     = $headers
        ContentType = "application/json"
    }
    if ($null -ne $Body) { $params["Body"] = ($Body | ConvertTo-Json -Depth 8) }
    Invoke-RestMethod @params
}

function Wait-Tcp([string]$HostName, [int]$Port, [int]$Seconds) {
    for ($i = 0; $i -lt $Seconds; $i++) {
        try {
            $client = New-Object System.Net.Sockets.TcpClient
            $client.Connect($HostName, $Port)
            $client.Close()
            return $true
        } catch { Start-Sleep -Seconds 1 }
    }
    return $false
}

function Wait-Core([int]$Seconds) {
    for ($i = 0; $i -lt $Seconds; $i++) {
        try {
            $health = Invoke-RestMethod "$CoreUrl/actuator/health" -TimeoutSec 2
            if ($health.status -eq "UP") { return $true }
        } catch { }
        Start-Sleep -Seconds 1
    }
    return $false
}

function Resolve-DeepSeekKey {
    if ($env:DEEPSEEK_API_KEY) { return $env:DEEPSEEK_API_KEY }
    $store = Join-Path $env:USERPROFILE ".dsh/.credentials.yaml"
    if (Test-Path $store) {
        $line = Get-Content $store | Where-Object { $_ -match "DEEPSEEK_API_KEY" } | Select-Object -First 1
        $match = [regex]::Match($line, 'DEEPSEEK_API_KEY"?\s*:\s*"?([^"\s]+)')
        if ($match.Success) { return $match.Groups[1].Value }
    }
    return $null
}

function Start-Tunnel {
    return Start-Process -FilePath "ssh" -PassThru -WindowStyle Hidden -ArgumentList @(
        "-i", $SshKey, "-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=no",
        "-o", "ExitOnForwardFailure=yes", "-o", "ServerAliveInterval=15",
        "-o", "ServerAliveCountMax=3", "-N", "-L", "8090:127.0.0.1:8090", $SshTarget)
}

function Ensure-Tunnel {
    if (Wait-Tcp "127.0.0.1" 8090 1) { return }
    Write-Host "ssh tunnel is down; restarting"
    if ($script:tunnel -and -not $script:tunnel.HasExited) {
        Stop-Process -Id $script:tunnel.Id -Force -ErrorAction SilentlyContinue
    }
    $script:tunnel = Start-Tunnel
    if (-not (Wait-Tcp "127.0.0.1" 8090 20)) { throw "ssh tunnel did not come up" }
}

$CoreUrl = if ($ExistingCoreUrl) { $ExistingCoreUrl.TrimEnd("/") } else { "http://127.0.0.1:$CorePort" }

if (-not $ExistingCoreUrl -and -not (Test-Path $CoreJar)) {
    throw "Core jar not found: $CoreJar. Run 'mvn -DskipTests package' in backend first."
}
New-Item -ItemType Directory -Force -Path $RunDir | Out-Null
$storage = Join-Path $RunDir "storage"
New-Item -ItemType Directory -Force -Path $storage | Out-Null

if (-not $ServerToken) {
    Write-Step "read native server token over ssh"
    $remote = "grep '^SMARTMAIL_NATIVE_SERVER_TOKEN=' $SshRemoteEnv | cut -d= -f2-"
    $ServerToken = (ssh -i $SshKey -o BatchMode=yes -o StrictHostKeyChecking=no $SshTarget $remote | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or -not $ServerToken) {
        throw "Could not read $SshRemoteEnv on $SshTarget. Pass -ServerToken explicitly."
    }
}
if (-not $ServerToken) { throw "SMARTMAIL_NATIVE_SERVER_TOKEN is required (or readable via ssh)." }

$deepseek = Resolve-DeepSeekKey
if (-not $deepseek) {
    throw "dsh headless needs DEEPSEEK_API_KEY. Export it or sign in through the dsh web Models page first."
}

$tunnel = $null
$core = $null
try {
    Write-Step "open ssh tunnel 127.0.0.1:8090 -> server 127.0.0.1:8090"
    Ensure-Tunnel

    Write-Step "start Core locally (sqlite profile, client side)"
    if ($ExistingCoreUrl) {
        Write-Host "attaching to existing Core at $CoreUrl"
        if (-not (Wait-Core 30)) { throw "Existing Core at $CoreUrl is not healthy" }
    } else {
        $env:SMARTMAIL_SQLITE_PORT = "$CorePort"
        $env:SMARTMAIL_SQLITE_BIND = "127.0.0.1"
        $env:SMARTMAIL_SQLITE_PATH = Join-Path $storage "smartmail.db"
        $env:SMARTMAIL_STORAGE_PATH = Join-Path $storage "attachments"
        $env:SMARTMAIL_TOKEN_SECRET = [guid]::NewGuid().ToString("N") + [guid]::NewGuid().ToString("N")
        $env:SMARTMAIL_NATIVE_SERVER_BASE_URL = "http://127.0.0.1:8090"
        $env:SMARTMAIL_NATIVE_SERVER_TOKEN = $ServerToken
        $env:SMARTMAIL_NATIVE_MAIL_DOMAIN = $Domain
        $env:SMARTMAIL_AI_ENABLED = "false"
        $env:SMARTMAIL_AGENT_KEY_STUB_ENABLED = "false"
        $coreLog = Join-Path $RunDir "core.log"
        $coreErr = Join-Path $RunDir "core.err.log"
        $core = Start-Process -FilePath "java" -PassThru -WindowStyle Hidden `
            -RedirectStandardOutput $coreLog -RedirectStandardError $coreErr `
            -ArgumentList @("-jar", $CoreJar, "--spring.profiles.active=sqlite")
        if (-not (Wait-Core 90)) {
            Get-Content $coreLog -Tail 30 -ErrorAction SilentlyContinue
            throw "Core did not become healthy; see $coreLog"
        }
    }

    Write-Step "register/login"
    try {
        Invoke-Api -Method Post -Path "/api/v1/auth/register" -Body @{ email = $Account; username = "mcpdemo"; password = $Password } | Out-Null
    } catch { }
    $token = (Invoke-Api -Method Post -Path "/api/v1/auth/login" -Body @{ email = $Account; password = $Password }).data.token

    Write-Step "create native mailbox on the cloud Server"
    Ensure-Tunnel
    $localPart = "mcpdemo" + (Get-Random -Maximum 9999)
    $mailbox = Invoke-Api -Method Post -Path "/api/v1/native-mailboxes" -Token $token `
        -Body @{ localPart = $localPart; displayName = "MCP Demo" }
    $mailboxId = [long]$mailbox.data.id
    $address = [string]$mailbox.data.address
    Write-Host "mailbox: $address"

    Write-Step "issue Agent Key (APPROVAL_REQUIRED)"
    $issued = Invoke-Api -Method Post -Path "/api/v1/mailboxes/NATIVE/$mailboxId/agent-keys" -Token $token `
        -Body @{ name = "dsh-mcp-demo"; readAllowed = $true; sendPolicy = "APPROVAL_REQUIRED" }
    $key = [string]$issued.data.key
    Write-Host "key prefix: $($issued.data.agentKey.keyPrefix)"

    Write-Step "deliver one real SMTP message to the public inbound port"
    $subject = "MCP demo $((Get-Date).ToString('HHmmss'))"
    $message = New-Object System.Net.Mail.MailMessage
    $message.From = New-Object System.Net.Mail.MailAddress("boss@example.net", "Boss")
    $message.To.Add($address)
    $message.Subject = $subject
    $message.Body = "Please confirm the Q4 budget before Friday. Total 120000 CNY."
    $smtp = New-Object System.Net.Mail.SmtpClient($SmtpHost, $SmtpPort)
    $smtp.Timeout = 15000
    $smtp.Send($message)
    $smtp.Dispose()
    Write-Host "delivered to $address at ${SmtpHost}:$SmtpPort"

    Write-Step "sync into the local Core"
    Ensure-Tunnel
    $imported = 0
    for ($i = 0; $i -lt 6 -and $imported -eq 0; $i++) {
        $sync = Invoke-Api -Method Post -Path "/api/v1/native-mailboxes/$mailboxId/sync" -Token $token
        $imported = [int]$sync.data.imported
        if ($imported -eq 0) { Start-Sleep -Seconds 2 }
    }
    Write-Host "imported=$imported"
    if ($imported -eq 0) { throw "Sync imported 0 messages; check the server inbound port and domain." }

    Write-Step "run local dsh against the MCP endpoint"
    $patch = Join-Path $RunDir "smail-mcp.cordis.yml"
    @"
- insert:
    - id: mcp-smail
      name: '@deepseek-ai/dsh-mcp-client'
      config:
        serverName: smail
        transport: streamable-http
        url: $CoreUrl/mcp
        headers:
          X-SMail-Key: !!js process.env.SMAIL_MCP_KEY
        failOnStartupError: true
"@ | Set-Content -Path $patch -Encoding Ascii

    $env:SMAIL_MCP_KEY = $key
    $env:DEEPSEEK_API_KEY = $deepseek
    $prompt = @"
Use the smail MCP tools. Call mcp__smail__smail_whoami, then
mcp__smail__smail_list_messages for INBOX, then mcp__smail__smail_get_message
for the newest item. Report the mailbox address, the subjects you see, and a
one-line summary of the newest message. Use the real tools, do not guess.
"@
    Push-Location (Resolve-Path (Join-Path $PSScriptRoot "../.."))
    try {
        dsh headless --patch $patch $prompt
    } finally {
        Pop-Location
    }

    Write-Host ""
    Write-Host "Demo complete. mailbox=$address keyPrefix=$($issued.data.agentKey.keyPrefix)"
} finally {
    if (-not $KeepRunning) {
        if ($core -and -not $core.HasExited) { Stop-Process -Id $core.Id -Force -ErrorAction SilentlyContinue }
        if ($tunnel -and -not $tunnel.HasExited) { Stop-Process -Id $tunnel.Id -Force -ErrorAction SilentlyContinue }
    }
}
