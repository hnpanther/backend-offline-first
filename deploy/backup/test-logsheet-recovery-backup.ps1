# Standalone Windows regression test with real tar and local service/database/S3 doubles.
$ErrorActionPreference = 'Stop'
$job = Join-Path $PSScriptRoot 'logsheet-recovery-backup.ps1'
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
function Start-Service { Add-Content -LiteralPath "$testRoot\order" -Value 'service start' }
function Stop-Service { Add-Content -LiteralPath "$testRoot\order" -Value 'service stop' }
$module = New-Module -Name RecoveryFixture -ScriptBlock {
    function psql.exe { $global:LASTEXITCODE = 0; 'test database' }
    function pg_restore.exe { $global:LASTEXITCODE = 0 }
    function pg_dump.exe {
        if ($args -notcontains '--exclude-schema=report') { throw 'The rebuilt report views must stay out of the dump' }
        $file = $args | Where-Object { $_ -like '--file=*' }
        [IO.File]::WriteAllText($file.Substring(7),'test dump')
        $global:LASTEXITCODE = 0
    }
    Export-ModuleMember -Function *
}
Import-Module $module
function aws.exe {
    $global:LASTEXITCODE = 0
    Add-Content -LiteralPath "$testRoot\aws-calls" -Value ($args -join ' ')
    if ($env:AWS_ACCESS_KEY_ID -ne 'fixture-id' -or $env:AWS_SECRET_ACCESS_KEY -ne 'example=value') { throw 'Credential parsing failed' }
    if ($args[0] -eq '--region') {
        # The application's bucket: its own region, endpoint and read-only profile.
        if (($args[0..5] -join ' ') -ne '--region us-east-1 --endpoint-url https://store.invalid --profile fixture-reader') { throw 'Bucket options missing' }
        $rest = @($args[6..($args.Count - 1)])
    } else {
        if ($args[0] -ne '--endpoint-url' -or $args[1] -ne 'https://fixture.invalid') { throw 'Endpoint missing' }
        $rest = @($args[2..($args.Count - 1)])
    }
    switch ($rest[1]) {
        'cp' {
            # The set and its checksum land beside each other, as the two objects of one key.
            if ($rest[3] -like '*.tar.sha256') {
                Copy-Item -LiteralPath $rest[2] -Destination "$testRoot\remote.tar.sha256"
                Set-Content -LiteralPath "$testRoot\sidecar-key" -Value $rest[3]
            } else {
                Copy-Item -LiteralPath $rest[2] -Destination "$testRoot\remote.tar"
                Set-Content -LiteralPath "$testRoot\set-key" -Value $rest[3]
                Remove-Item -LiteralPath "$testRoot\remote.tar.sha256" -ErrorAction SilentlyContinue
            }
        }
        'head-object' {
            # A store that kept fewer bytes than were sent.
            if (Test-Path -LiteralPath "$testRoot\short-upload") { '1' } else { [string](Get-Item -LiteralPath "$testRoot\remote.tar").Length }
        }
        'list-objects-v2' { '{"Contents":[{"Key":"site/a/20000101T000000Z-abc123.tar"},{"Key":"site/a/20000101T000000Z-abc123.tar.sha256"},{"Key":"site/a/unrelated.tar"}]}' }
        'delete-object' { Add-Content -LiteralPath "$testRoot\deletions" -Value $rest[-1] }
        'sync' {
            # The application's bucket is a directory per bucket under $testRoot\buckets.
            Add-Content -LiteralPath "$testRoot\order" -Value "sync $($rest[2])"
            $source = Join-Path "$testRoot\buckets" ($rest[2].Substring(5) -replace '/','\\')
            Copy-Item -Path "$source\*" -Destination $rest[3] -Recurse -Force
        }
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
    # An expired set and its checksum go together; an unrelated key stays.
    if ((Test-Path -LiteralPath "$destination\$stale") -or
        (@(Get-Content -LiteralPath "$testRoot\deletions") -join '|') -ne "site/a/$stale.tar|site/a/$stale.tar.sha256") { throw 'Incorrect pruning' }
    # One object holds the whole set, exactly its files, and the checksum object names and matches it.
    $setKey = (Get-Content -LiteralPath "$testRoot\set-key").Trim()
    $setId = [IO.Path]::GetFileNameWithoutExtension($setKey)
    if ($setKey -cne "s3://test-bucket/site/a/$setId.tar" -or
        (Get-Content -LiteralPath "$testRoot\sidecar-key").Trim() -cne "$setKey.sha256") { throw "Wrong keys: $setKey" }
    $members = (@(& tar.exe -tf "$testRoot\remote.tar" | Where-Object { $_ -ne './' } | Sort-Object) -join ' ')
    if ($members -cne './application.env ./attachments.tar ./compose.yaml ./db.dump ./imports.tar ./logs.tar ./SHA256SUMS ./source.txt ./template-guides.tar') { throw "Wrong bundle: $members" }
    $hashLine = (Get-Content -LiteralPath "$testRoot\remote.tar.sha256").Trim()
    $remoteHash = (Get-FileHash -Algorithm SHA256 -LiteralPath "$testRoot\remote.tar").Hash.ToLowerInvariant()
    if ($hashLine -cne "$remoteHash  $setId.tar") { throw "Checksum object does not match: $hashLine" }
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

    # Attachments in an S3 bucket: attachments.tar is made from the application's prefix while the
    # service is stopped; ATTACH_DIR is not needed then, and expiry follows S3_ENABLED.
    $app = (New-Item -ItemType Directory -Path "$testRoot\buckets\app-files\logsheet\attachments\2026\12\08").FullName
    [IO.File]::WriteAllBytes("$app\kept.webp",[byte[]](1,0,13,10,255))
    $null = New-Item -ItemType Directory -Path "$destination\$stale"
    Set-Content -LiteralPath "$destination\$stale\SHA256SUMS" -Value 'fixture'
    $s3Settings = @($settings | Where-Object { $_ -notmatch '^(S3_PRUNE|ATTACH_DIR)=' }) + @(
        'ATTACH_S3_URI=s3://app-files/logsheet/attachments/','ATTACH_S3_ENDPOINT_URL=https://store.invalid',
        'ATTACH_S3_PROFILE=fixture-reader')
    [IO.File]::WriteAllLines($configPath,$s3Settings)
    foreach ($file in 'order','aws-calls','remote.tar','deletions') { Remove-Item -LiteralPath "$testRoot\$file" -ErrorAction SilentlyContinue }
    $setPath = (@(& $job -ConfigFile $configPath) | Where-Object { $_ -like 'Local set: *' }) -replace '^Local set: ',''
    $listing = @(& tar.exe -tf "$setPath\attachments.tar")
    if (@($listing | Where-Object { $_ -like '*.webp' }).Count -ne 1) { throw "Wrong attachment archive: $listing" }
    $s3Files = (New-Item -ItemType Directory -Path "$testRoot\s3-files").FullName
    & tar.exe -xf "$setPath\attachments.tar" -C $s3Files
    if ((Get-FileHash "$s3Files\2026\12\08\kept.webp").Hash -ne (Get-FileHash "$app\kept.webp").Hash) { throw 'Attachment bytes differ' }
    if (Test-Path -LiteralPath "$setPath\.attachments") { throw 'Staging copy left in the set' }
    $order = @(Get-Content -LiteralPath "$testRoot\order") -join '|'
    if ($order -ne 'service stop|sync s3://app-files/logsheet/attachments/|service start') { throw "Wrong order: $order" }
    $calls = @(Get-Content -LiteralPath "$testRoot\aws-calls")
    if (!($calls -like "--region us-east-1 --endpoint-url https://store.invalid --profile fixture-reader s3 sync s3://app-files/logsheet/attachments/ $setPath.partial\.attachments --only-show-errors --no-progress")) { throw 'Bucket copy options missing' }
    if ($calls -match '--delete') { throw 'The bucket copy must never delete' }
    $s3Set = (New-Item -ItemType Directory -Path "$testRoot\s3-set").FullName
    & tar.exe -xf "$testRoot\remote.tar" -C $s3Set
    if ((Get-FileHash "$s3Set\attachments.tar").Hash -ne (Get-FileHash "$setPath\attachments.tar").Hash) { throw 'Uploaded archive differs' }
    if ((Test-Path -LiteralPath "$destination\$stale") -or
        @(Get-Content -LiteralPath "$testRoot\deletions")[0] -ne "site/a/$stale.tar") { throw 'Expiry did not follow S3_ENABLED' }

    # S3_PRUNE=0 keeps every remote set.
    Remove-Item -LiteralPath "$testRoot\deletions"
    [IO.File]::WriteAllLines($configPath,$s3Settings + @('S3_PRUNE=0'))
    $null = & $job -ConfigFile $configPath
    if (Test-Path -LiteralPath "$testRoot\deletions") { throw 'S3_PRUNE=0 deleted a remote set' }

    # A store that keeps fewer bytes than were sent fails the job: no checksum object, no expiry,
    # no temporary bundle left behind, and the local set stays complete for a retry.
    $null = New-Item -ItemType Directory -Path "$destination\$stale"
    Set-Content -LiteralPath "$destination\$stale\SHA256SUMS" -Value 'fixture'
    [IO.File]::WriteAllLines($configPath,$s3Settings)
    New-Item -ItemType File -Path "$testRoot\short-upload" | Out-Null
    $refused = $false
    try { $null = & $job -ConfigFile $configPath } catch { $refused = "$_" -like '*Uploaded set is 1 bytes*' }
    Remove-Item -LiteralPath "$testRoot\short-upload"
    if (!$refused) { throw 'A short upload was accepted' }
    if ((Test-Path -LiteralPath "$testRoot\remote.tar.sha256") -or (Test-Path -LiteralPath "$testRoot\deletions") -or
        !(Test-Path -LiteralPath "$destination\$stale") -or
        @(Get-ChildItem -LiteralPath $destination -Filter '*.upload.partial*').Count -ne 0) { throw 'A short upload left the wrong state' }
    Remove-Item -LiteralPath "$destination\$stale" -Recurse

    # The recovery upload must never land inside the prefix the application sweeps, nor the reverse.
    foreach ($clash in @(@('app-files','logsheet'),@('app-files','logsheet/attachments/sets'))) {
        $clashSettings = @($s3Settings | Where-Object { $_ -notmatch '^(S3_BUCKET|S3_PREFIX|S3_ENDPOINT_URL)=' }) +
            @("S3_BUCKET=$($clash[0])","S3_PREFIX=$($clash[1])",'S3_ENDPOINT_URL=https://store.invalid')
        [IO.File]::WriteAllLines($configPath,$clashSettings)
        $refused = $false
        try { & $job -ConfigFile $configPath } catch { $refused = "$_" -like '*overlap*' }
        if (!$refused) { throw "Overlap accepted: $($clash -join '/')" }
    }
    # Without ATTACH_S3_URI, ATTACH_DIR is required again.
    [IO.File]::WriteAllLines($configPath,@($s3Settings | Where-Object { $_ -notlike 'ATTACH_S3_URI=*' }))
    $refused = $false
    try { & $job -ConfigFile $configPath } catch { $refused = "$_" -like '*Missing ATTACH_DIR*' }
    if (!$refused) { throw 'ATTACH_DIR not required without ATTACH_S3_URI' }

    # Reference documents in the same bucket (roadmap §63): template-guides.tar is made from
    # <prefix>reference-documents/ and GUIDE_DIR is not needed.
    $docs = (New-Item -ItemType Directory -Path "$testRoot\buckets\app-files\logsheet\reference-documents\2026\12\12").FullName
    [IO.File]::WriteAllBytes("$docs\manual.pdf",[byte[]](37,80,68,70,45,49))
    $docSettings = @($s3Settings | Where-Object { $_ -notmatch '^GUIDE_DIR=' }) +
        @('GUIDE_S3_URI=s3://app-files/logsheet/reference-documents/','S3_PRUNE=0')
    [IO.File]::WriteAllLines($configPath,$docSettings)
    Remove-Item -LiteralPath "$testRoot\aws-calls" -ErrorAction SilentlyContinue
    $docSet = (@(& $job -ConfigFile $configPath) | Where-Object { $_ -like 'Local set: *' }) -replace '^Local set: ',''
    $docFiles = (New-Item -ItemType Directory -Path "$testRoot\doc-files").FullName
    & tar.exe -xf "$docSet\template-guides.tar" -C $docFiles
    if ((Get-FileHash "$docFiles\2026\12\12\manual.pdf").Hash -ne (Get-FileHash "$docs\manual.pdf").Hash) { throw 'Document bytes differ' }
    if (Test-Path -LiteralPath "$docSet\.template-guides") { throw 'Staging copy left in the set' }
    if (!(@(Get-Content -LiteralPath "$testRoot\aws-calls") -like "*s3 sync s3://app-files/logsheet/reference-documents/ $docSet.partial\.template-guides*")) { throw 'Documents not copied from the bucket' }
    [IO.File]::WriteAllLines($configPath,@($docSettings | Where-Object { $_ -notlike 'GUIDE_S3_URI=*' }))
    $refused = $false
    try { & $job -ConfigFile $configPath } catch { $refused = "$_" -like '*Missing GUIDE_DIR*' }
    if (!$refused) { throw 'GUIDE_DIR not required without GUIDE_S3_URI' }
    Write-Output 'Windows configuration, archive bytes, upload, retention, attachments and reference documents from S3 passed.'
} finally {
    Remove-Module RecoveryFixture
    if ([IO.Path]::GetDirectoryName($testRoot) -eq [IO.Path]::GetTempPath().TrimEnd('\') -and
        [IO.Path]::GetFileName($testRoot) -match '^logsheet-backup-test-[a-f0-9]{32}$') {
        Remove-Item -LiteralPath $testRoot -Recurse -Force
    }
}
