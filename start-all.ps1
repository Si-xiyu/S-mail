<#
.SYNOPSIS
    SmartMail 4-service launcher (Agent: 8000 / Backend: 8080 / Native Server: 8090 / Frontend: 5173, auto-shifts on port conflicts)
.DESCRIPTION
    Uses H2 in-memory DB (dev profile) by default and seeds demo accounts, while starting Native Mail Server (8090/2525).
    If a default port is busy (e.g. Windows portproxy on 8080), the next available port is selected automatically.
    For MySQL 8, run backend/src/main/resources/db/mysql/01_schema.sql on a new database, or apply
    the missing 03..11 upgrade scripts in numeric order to an existing database (never drop it), then
    pass -Profile mysql. This launcher does not run migrations.
#>
param(
    [ValidateSet("dev", "mysql")]
    [string]$Profile = "dev",
    [string]$PythonExe = "",
    [int]$BackendPort = 8080,
    [int]$AgentPort = 8000,
    [int]$NativeServerPort = 8090,
    [int]$NativeSmtpPort = 2525,
    [int]$FrontendPort = 5173
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $MyInvocation.MyCommand.Path

function Test-PortInUse {
    param([int]$Port)

    try {
        $conn = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
        if ($conn) {
            return @($conn | Select-Object -First 1)[0].OwningProcess
        }
    } catch {
        # Fallback to socket bind check below if Get-NetTCPConnection is unavailable
    }

    $listener = $null
    try {
        $listener = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Loopback, $Port)
        $listener.Start()
        return $null
    } catch {
        return -1
    } finally {
        if ($listener) {
            try { $listener.Stop() } catch {}
        }
    }
}

function Resolve-AvailablePort {
    param(
        [string]$ServiceName,
        [int]$PreferredPort,
        [int[]]$ReservedPorts = @()
    )

    $port = $PreferredPort
    for ($attempt = 0; $attempt -lt 20; $attempt++) {
        if ($ReservedPorts -contains $port) {
            $port++
            continue
        }

        $ownerPid = Test-PortInUse -Port $port
        if ($null -eq $ownerPid) {
            if ($port -ne $PreferredPort) {
                Write-Host "  -> $ServiceName switched to available port: $port" -ForegroundColor Yellow
            }
            return $port
        }

        if ($attempt -eq 0) {
            $ownerDesc = "unknown process"
            if ($ownerPid -gt 0) {
                $proc = Get-Process -Id $ownerPid -ErrorAction SilentlyContinue
                if ($proc) {
                    $ownerDesc = "$($proc.ProcessName) (PID: $ownerPid)"
                    if ($proc.ProcessName -eq "svchost") {
                        $ownerDesc += " (possible iphlpsvc / netsh portproxy)"
                    }
                } else {
                    $ownerDesc = "PID: $ownerPid"
                }
            }
            Write-Host "[WARN] $ServiceName default port $port is in use ($ownerDesc), searching for free port..." -ForegroundColor Yellow
        }
        $port++
    }

    throw "Unable to find available port for $ServiceName (tried $PreferredPort..$($port - 1))"
}

if (-not $PythonExe) {
    foreach ($candidate in @("D:\code\python\python.exe", "python")) {
        if (Get-Command $candidate -ErrorAction SilentlyContinue) {
            $PythonExe = $candidate
            break
        }
    }
}

$AgentPort = Resolve-AvailablePort -ServiceName "Agent" -PreferredPort $AgentPort
$BackendPort = Resolve-AvailablePort -ServiceName "Backend" -PreferredPort $BackendPort -ReservedPorts @($AgentPort)
$NativeServerPort = Resolve-AvailablePort -ServiceName "NativeServer" -PreferredPort $NativeServerPort -ReservedPorts @($AgentPort, $BackendPort)
$NativeSmtpPort = Resolve-AvailablePort -ServiceName "NativeSmtp" -PreferredPort $NativeSmtpPort -ReservedPorts @($AgentPort, $BackendPort, $NativeServerPort)
$FrontendPort = Resolve-AvailablePort -ServiceName "Frontend" -PreferredPort $FrontendPort -ReservedPorts @($AgentPort, $BackendPort, $NativeServerPort, $NativeSmtpPort)

$NativeServerToken = if ($env:SMARTMAIL_NATIVE_SERVER_TOKEN) { $env:SMARTMAIL_NATIVE_SERVER_TOKEN } else { "smartmail-server-dev-token" }
$NativeMailDomain = if ($env:SMARTMAIL_NATIVE_MAIL_DOMAIN) { $env:SMARTMAIL_NATIVE_MAIL_DOMAIN } else { "smail.local" }
$ProviderAllowedHosts = if ($env:SMARTMAIL_PROVIDER_ALLOWED_HOSTS) { $env:SMARTMAIL_PROVIDER_ALLOWED_HOSTS } else { "imap.qq.com,smtp.qq.com" }

foreach ($key in @("SMARTMAIL_GMAIL_CLIENT_ID", "SMARTMAIL_GMAIL_CLIENT_SECRET", "SMARTMAIL_GMAIL_CALLBACK", "SMARTMAIL_GMAIL_PROXY")) {
    if (-not [Environment]::GetEnvironmentVariable($key, "Process")) {
        $userVal = [Environment]::GetEnvironmentVariable($key, "User")
        if ($userVal) {
            [Environment]::SetEnvironmentVariable($key, $userVal, "Process")
        }
    }
}
$GmailConfigured = (-not [string]::IsNullOrWhiteSpace($env:SMARTMAIL_GMAIL_CLIENT_ID)) -and (-not [string]::IsNullOrWhiteSpace($env:SMARTMAIL_GMAIL_CLIENT_SECRET))
if ($GmailConfigured -and [string]::IsNullOrWhiteSpace($env:SMARTMAIL_GMAIL_CALLBACK)) {
    [Environment]::SetEnvironmentVariable("SMARTMAIL_GMAIL_CALLBACK", "http://localhost:$FrontendPort/api/v1/mail-accounts/gmail/callback", "Process")
}

Write-Host "===============================================" -ForegroundColor Cyan
Write-Host "  SmartMail Launcher (Profile: $Profile)" -ForegroundColor Cyan
Write-Host ("  Gmail OAuth:  " + $(if ($GmailConfigured) { "Enabled via env (callback: $($env:SMARTMAIL_GMAIL_CALLBACK))" } else { "Not configured (set SMARTMAIL_GMAIL_* env vars)" })) -ForegroundColor $(if ($GmailConfigured) { "Green" } else { "Yellow" })
Write-Host "===============================================" -ForegroundColor Cyan

# 1. Start Python Agent
Write-Host "[1/4] Starting Agent service (http://127.0.0.1:$AgentPort)..." -ForegroundColor Green
Start-Process powershell -ArgumentList @(
    "-NoExit",
    "-Command",
    "`$env:SMARTMAIL_BACKEND_BASE_URL='http://127.0.0.1:$BackendPort'; Set-Location '$Root\agent'; & '$PythonExe' -m uvicorn app.main:app --host 127.0.0.1 --port $AgentPort"
)

# 2. Start Native Mail Server
Write-Host "[2/4] Starting Native Mail Server (http://127.0.0.1:$NativeServerPort, SMTP: $NativeSmtpPort)..." -ForegroundColor Green
Start-Process powershell -ArgumentList @(
    "-NoExit",
    "-Command",
    "`$env:SMARTMAIL_SERVER_PORT='$NativeServerPort'; `$env:SMARTMAIL_NATIVE_SMTP_PORT='$NativeSmtpPort'; `$env:SMARTMAIL_NATIVE_SERVER_TOKEN='$NativeServerToken'; `$env:SMARTMAIL_NATIVE_MAIL_DOMAIN='$NativeMailDomain'; Set-Location '$Root\server'; if (-not (Test-Path 'target\smartmail-server-0.1.0-SNAPSHOT.jar')) { mvn -DskipTests package }; if (`$LASTEXITCODE -eq 0 -or (Test-Path 'target\smartmail-server-0.1.0-SNAPSHOT.jar')) { java -jar target\smartmail-server-0.1.0-SNAPSHOT.jar }"
)

# 3. Start Spring Boot Backend (package first and launch via java -jar to avoid @argfile encoding issues on non-ASCII paths)
Write-Host "[3/4] Starting Spring Boot Backend (http://127.0.0.1:$BackendPort)..." -ForegroundColor Green
Start-Process powershell -ArgumentList @(
    "-NoExit",
    "-Command",
    "`$env:SERVER_PORT='$BackendPort'; `$env:SMARTMAIL_AGENT_BASE_URL='http://127.0.0.1:$AgentPort'; `$env:SMARTMAIL_NATIVE_SERVER_BASE_URL='http://127.0.0.1:$NativeServerPort'; `$env:SMARTMAIL_NATIVE_SERVER_TOKEN='$NativeServerToken'; `$env:SMARTMAIL_NATIVE_MAIL_DOMAIN='$NativeMailDomain'; `$env:SMARTMAIL_PROVIDER_ALLOWED_HOSTS='$ProviderAllowedHosts'; Set-Location '$Root\backend'; mvn -DskipTests package; if (`$LASTEXITCODE -eq 0) { java '-Djava.net.useSystemProxies=true' -jar target\smartmail-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=$Profile --server.address=127.0.0.1 }"
)

# 4. Start Vue 3 Frontend
Write-Host "[4/4] Starting Vue 3 Frontend (http://localhost:$FrontendPort)..." -ForegroundColor Green
Start-Process powershell -ArgumentList @(
    "-NoExit",
    "-Command",
    "`$env:VITE_API_TARGET='http://127.0.0.1:$BackendPort'; Set-Location '$Root\frontend'; npm run dev -- --port $FrontendPort --host localhost"
)

Write-Host ""
Write-Host "Services started in new windows (initial backend build takes ~15-30s):" -ForegroundColor Yellow
Write-Host "  Frontend:       http://localhost:$FrontendPort"
Write-Host "  Backend API:    http://127.0.0.1:$BackendPort"
Write-Host "  Native Server:  http://127.0.0.1:$NativeServerPort (SMTP: $NativeSmtpPort, domain: $NativeMailDomain)"
Write-Host "  Swagger UI:     http://127.0.0.1:$BackendPort/swagger-ui.html"
Write-Host "  Agent Health:   http://127.0.0.1:$AgentPort/plugin/v1/health"
Write-Host ""
Write-Host "Demo accounts (password: Password123!):" -ForegroundColor Cyan
Write-Host "  demo@smartmail.local / teacher@smartmail.local / alice@smartmail.local"
