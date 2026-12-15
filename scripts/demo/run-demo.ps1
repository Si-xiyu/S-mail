# SMail MCP + trigger hook demo (Windows PowerShell)
#
# Prerequisites:
#   1. Core is running with the dev profile (demo data enabled), e.g. on 127.0.0.1:8080
#   2. SMail Server is running and Core is configured with SMARTMAIL_NATIVE_* pointing at it
#   3. Python Agent plugin is running on Core's agent-base-url (for a real Bot answer)
#
# The script creates a native mailbox, issues a Key, registers a Bot trigger and a
# Webhook trigger, delivers one SMTP message, syncs, and prints the Bot run session
# plus the local external Agent's webhook/MCP activity.

param(
    [string]$CoreUrl = "http://127.0.0.1:8080",
    [string]$SmtpHost = "127.0.0.1",
    [int]$SmtpPort = 2525,
    [string]$NativeDomain = "smail.local",
    [int]$LocalAgentPort = 8799,
    [string]$DemoLocalPart = "mcpdemo"
)

$ErrorActionPreference = "Stop"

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

Write-Host "== 1. login demo account =="
$login = Invoke-Api -Method Post -Path "/api/v1/auth/login" -Body @{
    email = "demo@smartmail.local"; password = "Password123!"
}
$token = $login.data.token

Write-Host "== 2. create native mailbox =="
$localPart = "$DemoLocalPart$(Get-Random -Maximum 9999)"
$mailbox = Invoke-Api -Method Post -Path "/api/v1/native-mailboxes" -Token $token -Body @{
    localPart = $localPart; displayName = "MCP Demo"
}
$mailboxId = [long]$mailbox.data.id
$address = [string]$mailbox.data.address
Write-Host "mailbox: $address (id=$mailboxId)"

Write-Host "== 3. issue Agent Key on the native mailbox =="
$issued = Invoke-Api -Method Post -Path "/api/v1/mailboxes/NATIVE/$mailboxId/agent-keys" -Token $token -Body @{
    name = "mcp-demo-agent"; readAllowed = $true; sendPolicy = "APPROVAL_REQUIRED"
}
$smk = [string]$issued.data.key
Write-Host "key prefix: $($issued.data.agentKey.keyPrefix)"

Write-Host "== 4. register Bot trigger and Webhook trigger =="
$botTrigger = Invoke-Api -Method Post -Path "/api/v1/agent-triggers" -Token $token -Body @{
    name = "demo mail -> bot"; triggerType = "MAIL_RECEIVED"; targetType = "BOT"
    botId = "builtin-assistant"; mailboxId = $mailboxId
}
$webhookTrigger = Invoke-Api -Method Post -Path "/api/v1/agent-triggers" -Token $token -Body @{
    name = "demo mail -> local agent"; triggerType = "MAIL_RECEIVED"; targetType = "WEBHOOK"
    webhookUrl = "http://127.0.0.1:$LocalAgentPort/hook"; mailboxId = $mailboxId
}
$secret = [string]$webhookTrigger.data.webhookSecret
Write-Host "bot trigger id=$($botTrigger.data.id), webhook trigger id=$($webhookTrigger.data.id)"

Write-Host "== 5. start local external agent =="
$agentLog = Join-Path $PSScriptRoot "local-agent.out.log"
$agentErr = Join-Path $PSScriptRoot "local-agent.err.log"
$env:SMK = $smk
$env:SM_WEBHOOK_SECRET = $secret
$env:SM_AGENT_PORT = "$LocalAgentPort"
$env:SMAIL_MCP_URL = "$CoreUrl/mcp"
$env:SM_AUTO_REPLY = "1"
$agent = Start-Process node -ArgumentList @("scripts/demo/local-agent.mjs") `
    -WorkingDirectory (Resolve-Path (Join-Path $PSScriptRoot "../..")) `
    -PassThru -RedirectStandardOutput $agentLog -RedirectStandardError $agentErr

try {
    for ($i = 0; $i -lt 40; $i++) {
        try {
            $health = Invoke-RestMethod -Uri "http://127.0.0.1:$LocalAgentPort/health" -TimeoutSec 1
            if ($health.ok) { break }
        } catch { Start-Sleep -Milliseconds 250 }
    }
    if (-not $health.ok) { throw "local agent did not start; see $agentErr" }

    Write-Host "== 6. deliver one SMTP message =="
    $subject = "MCP demo inbound $(Get-Date -Format 'HHmmss')"
    $message = New-Object System.Net.Mail.MailMessage
    $message.From = "alice@example.net"
    $message.To.Add($address)
    $message.Subject = $subject
    $message.Body = "Please confirm the quarterly budget before Friday."
    $client = New-Object System.Net.Mail.SmtpClient($SmtpHost, $SmtpPort)
    $client.Timeout = 10000
    $client.Send($message)
    $client.Dispose()
    Write-Host "delivered to $address at ${SmtpHost}:$SmtpPort"

    Write-Host "== 7. sync native mailbox (this publishes the mail.received hook) =="
    $sync = Invoke-Api -Method Post -Path "/api/v1/native-mailboxes/$mailboxId/sync" -Token $token
    Write-Host "imported=$($sync.data.imported)"

    Write-Host "== 8. wait for triggers =="
    $deadline = (Get-Date).AddSeconds(20)
    do {
        Start-Sleep -Milliseconds 500
        $triggers = Invoke-Api -Method Get -Path "/api/v1/agent-triggers" -Token $token
        $botState = $triggers.data | Where-Object { $_.id -eq $botTrigger.data.id }
    } while ((Get-Date) -lt $deadline -and $botState.lastStatus -ne "OK" -and $botState.lastStatus -ne "FAILED")
    $triggers.data | Select-Object name, triggerType, targetType, enabled, lastStatus, lastSessionId | Format-Table -AutoSize

    Write-Host "== 9. bot run session =="
    if ($botState.lastSessionId) {
        $session = Invoke-Api -Method Get -Path "/api/v1/sessions/$($botState.lastSessionId)" -Token $token
        Write-Host "kind=$($session.data.kind) title=$($session.data.title)"
        foreach ($message in $session.data.messages) {
            Write-Host "[$($message.role)] $($message.content)"
        }
    } else {
        Write-Warning "Bot run session was not created; check lastStatus/lastDetail"
    }

    Write-Host "== 10. external MCP client reads the same mailbox =="
    $env:SMK = $smk
    node scripts/demo/mcp-client.mjs
    if ($LASTEXITCODE -ne 0) { throw "MCP client failed with exit code $LASTEXITCODE" }

    Write-Host "== 11. local external agent log =="
    Get-Content $agentLog -ErrorAction SilentlyContinue | Select-Object -Last 30
    if ((Get-Item $agentErr -ErrorAction SilentlyContinue).Length -gt 0) {
        Get-Content $agentErr | Select-Object -Last 20
    }

    Write-Host ""
    Write-Host "Demo complete. Mailbox: $address, Key prefix: $($issued.data.agentKey.keyPrefix)"
} finally {
    if ($agent -and -not $agent.HasExited) {
        Stop-Process -Id $agent.Id -Force -ErrorAction SilentlyContinue
    }
}
