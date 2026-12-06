# Standalone Windows regression test with real tar and local service/database/S3 doubles.
$ErrorActionPreference = 'Stop'
$job = Join-Path $PSScriptRoot 'recovery-backup.ps1'
$testRoot = Join-Path ([IO.Path]::GetTempPath()) ('logsheet-backup-test-' + [guid]::NewGuid().ToString('N'))
$null = New-Item -ItemType Directory -Path $testRoot
$destination = (New-Item -ItemType Directory -Path "$testRoot\sets").FullName
$sourceDir = (New-Item -ItemType Directory -Path "$testRoot\source files").FullName
[IO.File]::WriteAllBytes("$sourceDir\sample",[byte[]](0,10,13,255))
Set-Content -LiteralPath "$testRoot\my compose.yml" -Value 'compose'
Set-Content -LiteralPath "$testRoot\app.env" -Value 'fixture'
$configPath = Join-Path $testRoot 'logsheet-recovery.env'
$stale = '20000101T000000Z-abc123'
$null = New-Item -ItemType Directory -Path "$destination\$stale"
Set-Content -LiteralPath "$destination\$stale\SHA256SUMS" -Value 'fixture'

function Get-Service { $service = [pscustomobject]@{Status='Running'}; $service | Add-Member ScriptMethod WaitForStatus {} -PassThru }
function Start-Service { }
function Stop-Service { }
$module = New-Module -Name RecoveryFixture -ScriptBlock {
    function psql.exe { $global:LASTEXITCODE = 0; 'test database' }
    function pg_restore.exe { $global:LASTEXITCODE = 0 }
    function pg_dump.exe {
        $file = $args | Where-Object { $_ -like '--file=*' }
        [IO.File]::WriteAllText($file.Substring(7),'test dump')
        $global:LASTEXITCODE = 0
    }
    Export-ModuleMember -Function *
}
Import-Module $module
function aws.exe {
    $global:LASTEXITCODE = 0
    if ($env:AWS_ACCESS_KEY_ID -ne 'fixture-id' -or $env:AWS_SECRET_ACCESS_KEY -ne 'example=value') { throw 'Credential parsing failed' }
    if ($args[0] -ne '--endpoint-url' -or $args[1] -ne 'https://fixture.invalid') { throw 'Endpoint missing' }
    switch ($args[3]) {
        'cp' { Copy-Item -LiteralPath $args[4] -Destination "$testRoot\remote.tar" }
        'list-objects-v2' { '{"Contents":[{"Key":"site/a/20000101T000000Z-abc123.tar"},{"Key":"site/a/unrelated.tar"}]}' }
        'delete-object' { Add-Content -LiteralPath "$testRoot\deletions" -Value $args[-1] }
        default { throw 'Unexpected AWS command' }
    }
}
$settings = @(
    'APP_UNIT=TestService',"DEST=$destination","ATTACH_DIR='$sourceDir'","IMPORT_DIR=$sourceDir",
    "GUIDE_DIR=$sourceDir","LOG_DIR=$sourceDir",'PG_BIN=RecoveryFixture','PGDATABASE=test','PGUSER=test',
    'PGPASSFILE=fixture','PGHOST=fixture','INCLUDE_COMPOSE=1',"COMPOSE_FILE='$testRoot\my compose.yml'",
    'INCLUDE_ENV=1',"APP_ENV_FILE=$testRoot\app.env",'RETENTION_DAYS=7','S3_ENABLED=1','S3_PRUNE=1',
    'S3_ENDPOINT_URL=https://fixture.invalid','S3_BUCKET=test-bucket','S3_PREFIX=site/a',
    'AWS_DEFAULT_REGION=test-region','AWS_ACCESS_KEY_ID=fixture-id','AWS_SECRET_ACCESS_KEY=example=value'
)
try {
    [IO.File]::WriteAllLines($configPath,$settings)
    & $job -ConfigFile $configPath
    if ((Test-Path -LiteralPath "$destination\$stale") -or
        (Get-Content -LiteralPath "$testRoot\deletions" -Raw).Trim() -ne "site/a/$stale.tar") { throw 'Incorrect pruning' }
    $restoreDir = (New-Item -ItemType Directory -Path "$testRoot\restore").FullName
    & tar.exe -xf "$testRoot\remote.tar" -C $restoreDir
    if ($LASTEXITCODE -ne 0) { throw 'Outer tar failed' }
    foreach ($line in [IO.File]::ReadAllLines("$restoreDir\SHA256SUMS")) {
        $hash,$file = $line -split '  ',2
        if ((Get-FileHash -LiteralPath "$restoreDir\$file").Hash -ine $hash) { throw "Checksum mismatch: $file" }
    }
    & tar.exe -xf "$restoreDir\logs.tar" -C $restoreDir
    if ($LASTEXITCODE -ne 0 -or (Get-FileHash "$restoreDir\sample").Hash -ne (Get-FileHash "$sourceDir\sample").Hash) { throw 'Log archive mismatch' }
    if (!(Test-Path "$restoreDir\compose.yaml") -or !(Test-Path "$restoreDir\application.env")) { throw 'Missing config' }
    Write-Output 'Windows configuration, archive bytes, upload and retention passed.'
} finally {
    Remove-Module RecoveryFixture
    if ([IO.Path]::GetDirectoryName($testRoot) -eq [IO.Path]::GetTempPath().TrimEnd('\') -and
        [IO.Path]::GetFileName($testRoot) -match '^logsheet-backup-test-[a-f0-9]{32}$') {
        Remove-Item -LiteralPath $testRoot -Recurse -Force
    }
}
