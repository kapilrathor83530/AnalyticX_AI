param(
    [switch]$Stop,
    [switch]$Distributed
)

$ErrorActionPreference = "Stop"
$RootDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$PidFile = Join-Path $RootDir ".analyticx_pids.json"

function Stop-AnalyticxStack {
    Write-Host "Stopping Analyticx AI stack..." -ForegroundColor Yellow
    if (Test-Path $PidFile) {
        try {
            $pids = Get-Content $PidFile -Raw | ConvertFrom-Json
            foreach ($entry in $pids.PSObject.Properties) {
                $procId = [int]$entry.Value
                if ($procId -gt 0) {
                    $p = Get-Process -Id $procId -ErrorAction SilentlyContinue
                    if ($p) {
                        Write-Host "Stopping $($entry.Name) process tree (PID $procId)..."
                        & taskkill /PID $procId /T /F | Out-Null
                    }
                }
            }
        } catch {}
        Remove-Item $PidFile -Force -ErrorAction SilentlyContinue
    }
    Write-Host "Done." -ForegroundColor Green
}

if ($Stop) {
    Stop-AnalyticxStack
    exit 0
}

function Resolve-JavaHome {
    if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\javac.exe"))) {
        return $env:JAVA_HOME
    }
    $candidates = @(
        (Get-ChildItem "$env:USERPROFILE\.vscode\extensions\redhat.java-*\jre\*" -ErrorAction SilentlyContinue | Sort-Object Name -Descending),
        (Get-ChildItem "C:\Program Files\Eclipse Adoptium\jdk-*" -ErrorAction SilentlyContinue | Sort-Object Name -Descending),
        (Get-ChildItem "C:\Program Files\Java\jdk-*" -ErrorAction SilentlyContinue | Sort-Object Name -Descending)
    ) | Where-Object { $_ -ne $null }
    foreach ($dir in $candidates) {
        if (Test-Path (Join-Path $dir.FullName "bin\javac.exe")) {
            return $dir.FullName
        }
    }
    throw "JDK 21+ (with javac.exe) not found. Set JAVA_HOME to your JDK 21+ directory."
}

function Wait-HttpHealthy([string]$Url, [int]$TimeoutSeconds = 60, [string]$Label = "Service") {
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        try {
            $resp = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3
            if ($resp.StatusCode -ge 200 -and $resp.StatusCode -lt 300) {
                Write-Host "  [READY] $Label ($Url)" -ForegroundColor Green
                return
            }
        } catch {}
        Start-Sleep -Seconds 2
    }
    Write-Warning "$Label did not respond at $Url within ${TimeoutSeconds}s (still starting in background)."
}

$JavaHome = Resolve-JavaHome
$PythonExe = "python"
$Token = if ($env:INTERNAL_SERVICE_TOKEN) { $env:INTERNAL_SERVICE_TOKEN } else { "analyticx-internal-dev-token" }
$Profile = if ($Distributed) { "prod" } else { "local" }

$LogDir = Join-Path $RootDir "logs"
New-Item -ItemType Directory -Path $LogDir -Force | Out-Null

Write-Host "============================================================" -ForegroundColor Cyan
Write-Host " Starting Analyticx AI Stack (Profile: $Profile)" -ForegroundColor Cyan
Write-Host " JAVA_HOME: $JavaHome" -ForegroundColor DarkCyan
Write-Host "============================================================" -ForegroundColor Cyan

# 1. Start Python Analytics Microservice on :8001
$PyOut = Join-Path $LogDir "python-analytics.out.log"
$PyErr = Join-Path $LogDir "python-analytics.err.log"
$PyCmd = "set INTERNAL_SERVICE_TOKEN=$Token&& set LLM_NUM_GPU=0&& set LLM_NUM_THREADS=6&& set LLM_MAX_CONCURRENT_REQUESTS=1&& $PythonExe -m uvicorn app.main:app --host 127.0.0.1 --port 8001"
$PyProc = Start-Process -FilePath "cmd.exe" -ArgumentList "/c $PyCmd" -WorkingDirectory (Join-Path $RootDir "backend") -RedirectStandardOutput $PyOut -RedirectStandardError $PyErr -PassThru -WindowStyle Hidden
Wait-HttpHealthy -Url "http://127.0.0.1:8001/health" -TimeoutSeconds 45 -Label "Python Analytics Service (:8001)"

# 2. Start Java Spring Boot Gateway on :8080
$JavaOut = Join-Path $LogDir "java-gateway.out.log"
$JavaErr = Join-Path $LogDir "java-gateway.err.log"
$JavaCmd = "set ""JAVA_HOME=$JavaHome""&& set SPRING_PROFILE=$Profile&& set PYTHON_SERVICE_URL=http://127.0.0.1:8001&& set INTERNAL_SERVICE_TOKEN=$Token&& .\mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=$Profile"
$JavaProc = Start-Process -FilePath "cmd.exe" -ArgumentList "/c $JavaCmd" -WorkingDirectory (Join-Path $RootDir "backend-java") -RedirectStandardOutput $JavaOut -RedirectStandardError $JavaErr -PassThru -WindowStyle Hidden
Wait-HttpHealthy -Url "http://127.0.0.1:8080/actuator/health" -TimeoutSeconds 90 -Label "Java Spring Boot Gateway (:8080)"

# 3. Start Vite Frontend on :5173
$FeOut = Join-Path $LogDir "frontend.out.log"
$FeErr = Join-Path $LogDir "frontend.err.log"
$FeProc = Start-Process -FilePath "cmd.exe" -ArgumentList "/c npm run dev -- --port 5173 --host localhost" -WorkingDirectory (Join-Path $RootDir "frontend") -RedirectStandardOutput $FeOut -RedirectStandardError $FeErr -PassThru -WindowStyle Hidden
Wait-HttpHealthy -Url "http://localhost:5173" -TimeoutSeconds 30 -Label "Vite React UI (:5173)"

@{
    python_pid = $PyProc.Id
    java_pid   = $JavaProc.Id
    frontend_pid = $FeProc.Id
} | ConvertTo-Json | Set-Content $PidFile -Encoding UTF8

Write-Host ""
Write-Host "Analyticx AI is running cleanly:" -ForegroundColor Green
Write-Host "  UI (Frontend)        : http://localhost:5173"
Write-Host "  Java API Gateway     : http://localhost:8080/api/v1/health"
Write-Host "  Actuator Metrics     : http://localhost:8080/actuator/health"
Write-Host "  Python Microservice  : http://127.0.0.1:8001/health"
Write-Host "  Logs                 : $LogDir"
Write-Host "To stop all services : .\start_analyticx.ps1 -Stop" -ForegroundColor Yellow
