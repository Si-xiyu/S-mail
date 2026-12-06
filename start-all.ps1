<#
.SYNOPSIS
    SmartMail 三服务一键启动脚本（默认 Agent: 8000 / Backend: 8080 / Frontend: 5173，端口冲突自动顺延）
.DESCRIPTION
    默认使用 H2 内存数据库（dev profile）并自动灌入演示账号与示例邮件。
    若默认端口被占用（例如系统 portproxy 或其他进程占用 8080），会自动选择下一个可用端口并联动配置三服务。
    如需使用 MySQL 8，请先执行 backend/src/main/resources/db/mysql/01_schema.sql，
    并传入 -Profile mysql 启动。
#>
param(
    [ValidateSet("dev", "mysql")]
    [string]$Profile = "dev",
    [string]$PythonExe = "",
    [int]$BackendPort = 8080,
    [int]$AgentPort = 8000,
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
                Write-Host "  -> $ServiceName 自动改用可用端口: $port" -ForegroundColor Yellow
            }
            return $port
        }

        if ($attempt -eq 0) {
            $ownerDesc = "未知进程"
            if ($ownerPid -gt 0) {
                $proc = Get-Process -Id $ownerPid -ErrorAction SilentlyContinue
                if ($proc) {
                    $ownerDesc = "$($proc.ProcessName) (PID: $ownerPid)"
                    if ($proc.ProcessName -eq "svchost") {
                        $ownerDesc += "，可能是 iphlpsvc / netsh portproxy 转发规则"
                    }
                } else {
                    $ownerDesc = "PID: $ownerPid"
                }
            }
            Write-Host "[警告] $ServiceName 默认端口 $port 已被占用 ($ownerDesc)，正在查找空闲端口..." -ForegroundColor Yellow
        }
        $port++
    }

    throw "无法为 $ServiceName 找到可用端口（已尝试 $PreferredPort..$($port - 1)）"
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
$FrontendPort = Resolve-AvailablePort -ServiceName "Frontend" -PreferredPort $FrontendPort -ReservedPorts @($AgentPort, $BackendPort)

Write-Host "===============================================" -ForegroundColor Cyan
Write-Host "  SmartMail 三服务一键启动 (Profile: $Profile)" -ForegroundColor Cyan
Write-Host "===============================================" -ForegroundColor Cyan

# 1. 启动 Python Agent
Write-Host "[1/3] 启动 Agent 服务 (http://127.0.0.1:$AgentPort)..." -ForegroundColor Green
Start-Process powershell -ArgumentList @(
    "-NoExit",
    "-Command",
    "`$env:SMARTMAIL_BACKEND_BASE_URL='http://127.0.0.1:$BackendPort'; Set-Location '$Root\agent'; & '$PythonExe' -m uvicorn app.main:app --host 127.0.0.1 --port $AgentPort"
)

# 2. 启动 Spring Boot 后端（先打包再以 java -jar 启动，规避中文路径下 spring-boot:run 的 @argfile 编码问题）
Write-Host "[2/3] 启动 Spring Boot 后端 (http://127.0.0.1:$BackendPort)..." -ForegroundColor Green
Start-Process powershell -ArgumentList @(
    "-NoExit",
    "-Command",
    "`$env:SERVER_PORT='$BackendPort'; `$env:SMARTMAIL_AGENT_BASE_URL='http://127.0.0.1:$AgentPort'; Set-Location '$Root\backend'; mvn -DskipTests package; if (`$LASTEXITCODE -eq 0) { java -jar target\smartmail-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=$Profile }"
)

# 3. 启动 Vue 3 前端
Write-Host "[3/3] 启动 Vue 3 前端工作台 (http://127.0.0.1:$FrontendPort)..." -ForegroundColor Green
Start-Process powershell -ArgumentList @(
    "-NoExit",
    "-Command",
    "`$env:VITE_API_TARGET='http://127.0.0.1:$BackendPort'; Set-Location '$Root\frontend'; npm run dev -- --port $FrontendPort --host 127.0.0.1"
)

Write-Host ""
Write-Host "服务已在新窗口启动，首次后端编译约需 15-30 秒：" -ForegroundColor Yellow
Write-Host "  前端工作台:  http://127.0.0.1:$FrontendPort"
Write-Host "  后端 API:    http://127.0.0.1:$BackendPort"
Write-Host "  Swagger UI:  http://127.0.0.1:$BackendPort/swagger-ui.html"
Write-Host "  Agent 健康:  http://127.0.0.1:$AgentPort/plugin/v1/health"
Write-Host ""
Write-Host "演示账号 (统一密码: Password123!):" -ForegroundColor Cyan
Write-Host "  demo@smartmail.local / teacher@smartmail.local / alice@smartmail.local"
