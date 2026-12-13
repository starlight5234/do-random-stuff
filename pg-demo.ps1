
# ============================================================
# PostgreSQL Docker Setup - Windows
# Creates PostgreSQL 17 with 1 million sample users.
# Safe to rerun. Existing database data is preserved.
# ============================================================

$ErrorActionPreference = "Stop"

# Configuration
$ContainerName = "postgres-demo"
$Image = "postgres:17"
$Database = "demo"
$DbUser = "postgres"
$DataVolume = "postgres-demo-data"
$RowCount = 1000000

# Store everything in the directory containing this script
$ProjectDir = $PSScriptRoot
$SqlFile = Join-Path $ProjectDir "init.sql"

function Check-Command {
    param([string]$Name)

    if (-not (Get-Command $Name -ErrorAction SilentlyContinue)) {
        throw "$Name is not installed or not available in PATH."
    }
}

function Invoke-Docker {
    param([string[]]$Arguments)

    & docker @Arguments

    if ($LASTEXITCODE -ne 0) {
        throw "Docker command failed: docker $($Arguments -join ' ')"
    }
}

try {
    Write-Host "`n======================================" -ForegroundColor Cyan
    Write-Host " PostgreSQL Docker Setup" -ForegroundColor Cyan
    Write-Host "======================================`n" -ForegroundColor Cyan

    # 1. Check Docker
    Write-Host "[1/7] Checking Docker..."

    Check-Command "docker"

    & docker info *> $null

    if ($LASTEXITCODE -ne 0) {
        throw "Docker Desktop is not running. Start Docker Desktop and rerun this script."
    }

    Write-Host "Docker is running." -ForegroundColor Green

    # 2. Get database password
    Write-Host "`n[2/7] Database configuration..."

    $SecurePassword = Read-Host "Enter PostgreSQL password" -AsSecureString

    $BSTR = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($SecurePassword)

    try {
        $DbPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($BSTR)
    }
    finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($BSTR)
    }

    if ([string]::IsNullOrWhiteSpace($DbPassword)) {
        throw "Password cannot be empty."
    }

    # 3. Pull image
    Write-Host "`n[3/7] Checking PostgreSQL image..."

    Invoke-Docker @("pull", $Image)

    # 4. Create persistent volume
    Write-Host "`n[4/7] Checking persistent storage..."

    $ExistingVolumes = & docker volume ls -q

    if ($LASTEXITCODE -ne 0) {
        throw "Unable to list Docker volumes."
    }

    if ($ExistingVolumes -notcontains $DataVolume) {
        Write-Host "Creating Docker volume: $DataVolume"
        Invoke-Docker @("volume", "create", $DataVolume)
    }
    else {
        Write-Host "Existing Docker volume found. Preserving data." -ForegroundColor Green
    }

    # 5. Create or start container
    Write-Host "`n[5/7] Starting PostgreSQL..."

    $ExistingContainers = & docker ps -a --format "{{.Names}}"

    if ($LASTEXITCODE -ne 0) {
        throw "Unable to retrieve Docker containers."
    }

    $ContainerExists = $ExistingContainers -contains $ContainerName

    if ($ContainerExists) {
        $Status = docker inspect -f '{{.State.Running}}' $ContainerName

        if ($Status -ne "true") {
            Invoke-Docker @("start", $ContainerName)
        }

        Write-Host "Existing container found. Preserving its configuration and data." -ForegroundColor Yellow
    }
    else {
        $RunArgs = @(
            "run",
            "-d",
            "--name", $ContainerName,
            "--restart", "unless-stopped",
            "-p", "5432:5432",
            "-e", "POSTGRES_DB=$Database",
            "-e", "POSTGRES_USER=$DbUser",
            "-e", "POSTGRES_PASSWORD=$DbPassword",
            "-v", "${DataVolume}:/var/lib/postgresql/data",
            $Image
        )

        Invoke-Docker $RunArgs
    }

    # Clear the password variable as soon as possible
    $DbPassword = $null
    $SecurePassword = $null

    # 6. Wait for PostgreSQL readiness
    Write-Host "`n[6/7] Waiting for PostgreSQL..."

    $Ready = $false

    for ($i = 1; $i -le 60; $i++) {
        & docker exec $ContainerName pg_isready -U $DbUser -d $Database *> $null

        if ($LASTEXITCODE -eq 0) {
            $Ready = $true
            break
        }

        Start-Sleep -Seconds 2
        Write-Host "Waiting... ($i/60)"
    }

    if (-not $Ready) {
        throw "PostgreSQL did not become ready. Check: docker logs $ContainerName"
    }

    Write-Host "PostgreSQL is ready." -ForegroundColor Green

    # 7. Create and populate database
    Write-Host "`n[7/7] Creating and verifying sample data..."

    $Sql = @"
CREATE TABLE IF NOT EXISTS users (
    id BIGINT PRIMARY KEY,
    name VARCHAR(100),
    email VARCHAR(150),
    age INT,
    city VARCHAR(100),
    created_at TIMESTAMP
);

-- Only populate an empty table.
-- This prevents duplicate rows on subsequent runs.
INSERT INTO users (id, name, email, age, city, created_at)
SELECT
    i,
    'User_' || i,
    'user_' || i || '@example.com',
    18 + (random() * 50)::int,
    (ARRAY[
        'Mumbai',
        'Delhi',
        'Bangalore',
        'Pune',
        'Chennai',
        'Hyderabad'
    ])[1 + (random() * 5)::int],
    NOW() - (random() * INTERVAL '365 days')
FROM generate_series(1, $RowCount) AS i
WHERE NOT EXISTS (
    SELECT 1 FROM users LIMIT 1
);

ANALYZE users;
"@

    Set-Content -Path $SqlFile -Value $Sql -Encoding UTF8

    Get-Content -Path $SqlFile -Raw |
        docker exec -i $ContainerName psql `
            -v ON_ERROR_STOP=1 `
            -U $DbUser `
            -d $Database

    if ($LASTEXITCODE -ne 0) {
        throw "SQL execution failed. See PostgreSQL logs for details."
    }

    # Verify exact row count
    $Count = & docker exec $ContainerName psql `
        -U $DbUser `
        -d $Database `
        -tAc "SELECT COUNT(*) FROM users;"

    if ($LASTEXITCODE -ne 0) {
        throw "Could not verify row count."
    }

    $Count = [int64]("$Count".Trim())

    Write-Host "`n======================================" -ForegroundColor Cyan

    if ($Count -ne $RowCount) {
        throw "Expected $RowCount rows but found $Count."
    }

    Write-Host "SUCCESS!" -ForegroundColor Green
    Write-Host "PostgreSQL is ready with $Count users." -ForegroundColor Green

    Write-Host "`nConnection Details:"
    Write-Host "Host       : localhost"
    Write-Host "Port       : 5432"
    Write-Host "Database   : $Database"
    Write-Host "Username   : $DbUser"
    Write-Host "Password   : The password you entered"

    Write-Host "`nUseful Commands:"
    Write-Host "Connect    : docker exec -it $ContainerName psql -U $DbUser -d $Database"
    Write-Host "Logs       : docker logs $ContainerName"
    Write-Host "Stop       : docker stop $ContainerName"
    Write-Host "Start      : docker start $ContainerName"

    Write-Host "`n======================================" -ForegroundColor Cyan
}
catch {
    Write-Host "`nSETUP FAILED!" -ForegroundColor Red
    Write-Host $_.Exception.Message -ForegroundColor Red
    Write-Host "`nCheck Docker logs using: docker logs $ContainerName"
    exit 1
}
