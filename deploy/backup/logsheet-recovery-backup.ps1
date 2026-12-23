[CmdletBinding()]
param([string]$ConfigFile = (Join-Path $PSScriptRoot 'logsheet-recovery.env'))
$ErrorActionPreference = 'Stop'
$config = @{}
$clientSettings = @('PGHOST','PGPORT','PGDATABASE','PGUSER','PGPASSFILE','PGSSLMODE','PGSSLROOTCERT',
    'AWS_DEFAULT_REGION','AWS_PROFILE','AWS_ACCESS_KEY_ID','AWS_SECRET_ACCESS_KEY','AWS_SESSION_TOKEN','AWS_CA_BUNDLE')
$known = $clientSettings + @('APP_UNIT','APP_CONTAINER','ATTACH_DIR','IMPORT_DIR','GUIDE_DIR','LOG_DIR',
    'DEST','PG_BIN','INCLUDE_COMPOSE','COMPOSE_FILE','INCLUDE_ENV','APP_ENV_FILE','RETENTION_DAYS',
    'S3_ENABLED','S3_PRUNE','S3_BUCKET','S3_PREFIX','S3_ENDPOINT_URL',
    'ATTACH_S3_URI','GUIDE_S3_URI','IMPORT_S3_URI','ATTACH_S3_ENDPOINT_URL','ATTACH_S3_REGION','ATTACH_S3_PROFILE')
foreach ($line in [IO.File]::ReadAllLines((Resolve-Path -LiteralPath $ConfigFile).Path)) {
    if ($line -match '^\s*(#|$)') { continue }
    if ($line -cnotmatch '^([A-Z][A-Z0-9_]*)=(.*)$') { throw 'Invalid backup configuration line' }
    $key = $Matches[1]
    $value = $Matches[2]
    if ($known -cnotcontains $key) { throw "Unknown backup setting: $key" }
    if ($value -match '^([''"])(.*)\1$') { $value = $Matches[2] }
    $config[$key] = $value
}
function Enabled([string]$name) {
    if (!$config.ContainsKey($name)) { return $false }
    if ($config[$name] -notin '0','1') { throw "Expected 0 or 1 for $name" }
    return $config[$name] -eq '1'
}
foreach ($key in $clientSettings) {
    if ($config.ContainsKey($key)) { [Environment]::SetEnvironmentVariable($key,$config[$key],'Process') }
}
foreach ($key in 'DEST','LOG_DIR') {
    if (!$config[$key]) { throw "Missing $key" }
}
if (!$config.ATTACH_S3_URI -and !$config.ATTACH_DIR) { throw 'Missing ATTACH_DIR' }
if (!$config.IMPORT_S3_URI -and !$config.IMPORT_DIR) { throw 'Missing IMPORT_DIR' }
if (!$config.GUIDE_S3_URI -and !$config.GUIDE_DIR) { throw 'Missing GUIDE_DIR' }
$Destination = $config.DEST
$ServiceName = $config.APP_UNIT
$Container = $config.APP_CONTAINER
if ([bool]$ServiceName -eq [bool]$Container) { throw 'Set exactly one of APP_UNIT and APP_CONTAINER' }
$AttachmentDir = $config.ATTACH_DIR
$ImportDir = $config.IMPORT_DIR
$GuideDir = $config.GUIDE_DIR
$LogDir = $config.LOG_DIR
$PgBin = $config.PG_BIN
if (!$PgBin) { $PgBin = 'C:\Program Files\PostgreSQL\18\bin' }
$IncludeCompose = Enabled 'INCLUDE_COMPOSE'
$IncludeEnv = Enabled 'INCLUDE_ENV'
$ComposeFile = $config.COMPOSE_FILE
$AppEnvFile = $config.APP_ENV_FILE
$RetentionDays = 7
if ($config.ContainsKey('RETENTION_DAYS')) {
    if ($config.RETENTION_DAYS -notmatch '^(0|[1-9][0-9]{0,3})$') { throw 'Invalid RETENTION_DAYS' }
    $RetentionDays = [int]$config.RETENTION_DAYS
}
$S3Enabled = Enabled 'S3_ENABLED'
# Remote expiry follows the upload unless S3_PRUNE=0 says otherwise (Object Lock, a lifecycle rule).
$S3Prune = $S3Enabled
if ($config.S3_PRUNE) { $S3Prune = Enabled 'S3_PRUNE' }
$S3Bucket = $config.S3_BUCKET
$S3Prefix = $config.S3_PREFIX
$S3EndpointUrl = $config.S3_ENDPOINT_URL
function Run([string]$exe, [string[]]$arguments) {
    & $exe @arguments
    if ($LASTEXITCODE -ne 0) { throw "$exe failed ($LASTEXITCODE)" }
}
function Save-ContainerTar([string]$dir, [string]$outputPath) {
    # PowerShell 5.1 text redirection corrupts tar. Copy stdout bytes directly.
    if ($Container -cnotmatch '^[A-Za-z0-9][A-Za-z0-9_.-]*$' -or $dir -notmatch '^/[^"\\\r\n]*$') {
        throw 'Invalid container name or mount path'
    }
    $info = New-Object Diagnostics.ProcessStartInfo
    $info.FileName = 'docker.exe'
    $info.Arguments = 'exec {0} tar -cf - -C "{1}" .' -f $Container,$dir
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.RedirectStandardOutput = $true
    $output = [IO.File]::Open($outputPath,'CreateNew','Write','None')
    try {
        $proc = [Diagnostics.Process]::Start($info)
        try {
            $proc.StandardOutput.BaseStream.CopyTo($output)
            $proc.WaitForExit()
            if ($proc.ExitCode -ne 0) { throw "docker exec tar failed for $dir" }
        } finally { $proc.StandardOutput.Close(); $proc.Dispose() }
    } finally { $output.Dispose() }
}
$dirs = [ordered]@{attachments=$AttachmentDir; imports=$ImportDir; 'template-guides'=$GuideDir; logs=$LogDir}
if ($config.ATTACH_S3_URI) { $dirs.Remove('attachments') }
if ($config.IMPORT_S3_URI) { $dirs.Remove('imports') }
if ($config.GUIDE_S3_URI) { $dirs.Remove('template-guides') }
foreach ($key in 'PGHOST','PGDATABASE','PGUSER','PGPASSFILE') {
    if (![Environment]::GetEnvironmentVariable($key)) { throw "Missing $key" }
}
$awsArgs = @()
if ($S3Enabled) {
    if (!$env:AWS_DEFAULT_REGION -or $S3Bucket -cnotmatch '^[a-z0-9][a-z0-9.-]+$' -or
        $S3Prefix -cnotmatch '^[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*$') { throw 'Invalid S3 configuration' }
    $env:AWS_PAGER = ''
    if ($S3EndpointUrl) { $awsArgs += @('--endpoint-url',$S3EndpointUrl) }
}
# Files kept in the application's S3 bucket (APP_STORAGE_TYPE=s3, roadmap §63): each namespace's
# archive is made from its folder of the bucket. ATTACH_S3_ENDPOINT_URL, _REGION and _PROFILE reach
# the application's store, so they serve every namespace.
$s3Sources = [ordered]@{}
foreach ($pair in @(@('attachments','ATTACH_S3_URI'),@('imports','IMPORT_S3_URI'),@('template-guides','GUIDE_S3_URI'))) {
    $uri = $config[$pair[1]]
    if (!$uri) { continue }
    if ($uri -cnotmatch '^s3://[a-z0-9][a-z0-9.-]+/([A-Za-z0-9_.-]+/)*$') {
        throw "$($pair[1]) must look like s3://bucket/prefix/<namespace>/"
    }
    $s3Sources[$pair[0]] = $uri
}
$attachArgs = @()
if ($s3Sources.Count) {
    $env:AWS_PAGER = ''
    $region = $config.ATTACH_S3_REGION
    if (!$region) { $region = 'us-east-1' }
    $attachArgs = @('--region',$region)
    if ($config.ATTACH_S3_ENDPOINT_URL) { $attachArgs += @('--endpoint-url',$config.ATTACH_S3_ENDPOINT_URL) }
    if ($config.ATTACH_S3_PROFILE) { $attachArgs += @('--profile',$config.ATTACH_S3_PROFILE) }
    # The application's sweeps delete what no row names; the job's prune deletes old sets. Keep them apart.
    $remote = "s3://$S3Bucket/$S3Prefix/"
    foreach ($uri in $s3Sources.Values) {
        if ($S3Enabled -and [string]$config.ATTACH_S3_ENDPOINT_URL -ceq [string]$S3EndpointUrl -and
            ($remote.StartsWith($uri,[StringComparison]::Ordinal) -or
             $uri.StartsWith($remote,[StringComparison]::Ordinal))) {
            throw "S3_BUCKET/S3_PREFIX and $uri overlap"
        }
    }
}
$root = (Get-Item -LiteralPath $Destination -Force).FullName
$lock = [IO.File]::Open((Join-Path $root '.backup.lock'),'OpenOrCreate','ReadWrite','None')
try {
    $id = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ') + '-' + [guid]::NewGuid().ToString('N')
    $run = Join-Path $root "$id.partial"
    $null = New-Item -ItemType Directory -Path $run
    $files = @('db.dump','attachments.tar','imports.tar','template-guides.tar','logs.tar','source.txt')
    foreach ($config in @(
        @{enabled=$IncludeCompose; path=$ComposeFile; name='compose.yaml'},
        @{enabled=$IncludeEnv; path=$AppEnvFile; name='application.env'}
    )) {
        if ($config.enabled) {
            if (!(Test-Path -LiteralPath $config.path -PathType Leaf)) { throw "Missing $($config.name) source" }
            Copy-Item -LiteralPath $config.path -Destination (Join-Path $run $config.name)
            $files += $config.name
        }
    }
    Run "$PgBin\psql.exe" @('-X','-w','-At','-v','ON_ERROR_STOP=1','-c','SELECT current_database(), current_user, version()') |
        Set-Content -LiteralPath "$run\source.txt" -Encoding UTF8
    if ($Container) {
        $app = (Run 'docker.exe' @('inspect',$Container) | Out-String | ConvertFrom-Json)[0]
        if ($app.State.Status -ne 'running') { throw 'App container is not running' }
        foreach ($dir in $dirs.Values) {
            if ($app.Mounts.Destination -cnotcontains $dir) { throw "Missing mount $dir" }
        }
    } else {
        if ((Get-Service $ServiceName).Status -ne 'Running') { throw 'App service is not running' }
        foreach ($dir in $dirs.Values) {
            if (!(Test-Path -LiteralPath $dir -PathType Container)) { throw "Missing source $dir" }
            $source = (Get-Item -LiteralPath $dir).FullName.TrimEnd('\') + '\'
            if (($root.TrimEnd('\') + '\').StartsWith($source,[StringComparison]::OrdinalIgnoreCase)) {
                throw 'Destination inside source'
            }
        }
    }
    try {
        if (!$Container) {
            Stop-Service -Name $ServiceName
            (Get-Service $ServiceName).WaitForStatus('Stopped',[timespan]::FromMinutes(2))
        }
        # The schema "report" holds only views the application rebuilds, granted to a role a new server may lack.
        Run "$PgBin\pg_dump.exe" @('-w','-Fc','--exclude-schema=report',"--file=$run\db.dump","--dbname=$env:PGDATABASE")
        foreach ($name in $s3Sources.Keys) {
            # Copy the namespace's folder into the run, archive it like a directory, and drop the copy.
            $stage = (New-Item -ItemType Directory -Path (Join-Path $run ".$name")).FullName
            Run 'aws.exe' ($attachArgs + @('s3','sync',$s3Sources[$name],$stage,'--only-show-errors','--no-progress'))
            Run 'tar.exe' @('-cf',"$run\$name.tar",'-C',$stage,'.')
            Remove-Item -LiteralPath $stage -Recurse -Force
        }
        foreach ($name in $dirs.Keys) {
            if ($Container) { Save-ContainerTar $dirs[$name] "$run\$name.tar" }
            else { Run 'tar.exe' @('-cf',"$run\$name.tar",'-C',$dirs[$name],'.') }
        }
    } finally { if (!$Container) { Start-Service -Name $ServiceName } }
    Run "$PgBin\pg_restore.exe" @('--list',"$run\db.dump") | Out-Null
    foreach ($name in 'attachments','imports','template-guides','logs') { Run 'tar.exe' @('-tf',"$run\$name.tar") | Out-Null }
    $hashes = foreach ($file in $files) {
        (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $run $file)).Hash.ToLowerInvariant() + '  ' + $file
    }
    [IO.File]::WriteAllText("$run\SHA256SUMS",($hashes -join "`n") + "`n",[Text.Encoding]::ASCII)
    Rename-Item -LiteralPath $run -NewName $id
    $complete = Join-Path $root $id
    Write-Output "Local set: $complete"
    $cutoff = [DateTime]::UtcNow.AddDays(-$RetentionDays).ToString('yyyyMMddTHHmmssZ')
    $idPattern = '^[0-9]{8}T[0-9]{6}Z-([A-Za-z0-9]{6}|[0-9a-f]{32})\z'
    if ($S3Enabled) {
        # The off-host copy is ONE object: the whole set - db.dump, attachments.tar, imports.tar,
        # template-guides.tar (reference documents), logs.tar, source.txt, the selected configuration
        # files and SHA256SUMS - tarred together again, so a dump never travels without its files.
        $archive = Join-Path $root "$id.upload.partial"
        $sidecar = "$archive.sha256"
        try {
            Run 'tar.exe' @('-cf',$archive,'-C',$complete,'.')
            # Check the bundle before it leaves: exactly the set's files and nothing else.
            $expected = @(@($files + 'SHA256SUMS') | ForEach-Object { "./$_" } | Sort-Object)
            $actual = @(Run 'tar.exe' @('-tf',$archive) | Where-Object { $_ -ne './' } | Sort-Object)
            if (($actual -join '|') -cne ($expected -join '|')) { throw 'Upload bundle does not hold the set' }
            $sum = (Get-FileHash -Algorithm SHA256 -LiteralPath $archive).Hash.ToLowerInvariant()
            [IO.File]::WriteAllText($sidecar,"$sum  $id.tar`n",[Text.Encoding]::ASCII)
            $key = "$S3Prefix/$id.tar"
            Run 'aws.exe' ($awsArgs + @('s3','cp',$archive,"s3://$S3Bucket/$key",'--only-show-errors'))
            # Read the object back: a length that differs is a failed upload, and expiry does not run.
            $size = (Get-Item -LiteralPath $archive).Length
            $remoteSize = (Run 'aws.exe' ($awsArgs + @('s3api','head-object','--bucket',$S3Bucket,'--key',$key,
                '--query','ContentLength','--output','text')) | Out-String).Trim()
            if ($remoteSize -cne [string]$size) { throw "Uploaded set is $remoteSize bytes, expected $size" }
            # The checksum goes up only after the set is confirmed, so its presence means a whole upload.
            Run 'aws.exe' ($awsArgs + @('s3','cp',$sidecar,"s3://$S3Bucket/$key.sha256",'--only-show-errors'))
            Write-Output "Uploaded set: s3://$S3Bucket/$key ($size bytes, sha256 $sum)"
        } finally {
            foreach ($temp in $archive,$sidecar) { if (Test-Path -LiteralPath $temp) { Remove-Item -LiteralPath $temp } }
        }
        if ($S3Prune -and $RetentionDays -gt 0) {
            $listing = Run 'aws.exe' ($awsArgs + @('s3api','list-objects-v2','--bucket',$S3Bucket,'--prefix',"$S3Prefix/",'--delimiter','/','--output','json'))
            foreach ($obj in (($listing | Out-String | ConvertFrom-Json).Contents)) {
                $key = [string]$obj.Key
                if (!$key.StartsWith("$S3Prefix/",[StringComparison]::Ordinal)) { continue }
                $name = $key.Substring($S3Prefix.Length + 1)
                # A set and its checksum expire together.
                if ($name.EndsWith('.tar.sha256',[StringComparison]::Ordinal)) { $oldId = $name.Substring(0,$name.Length - 11) }
                elseif ($name.EndsWith('.tar',[StringComparison]::Ordinal)) { $oldId = $name.Substring(0,$name.Length - 4) }
                else { continue }
                if ($oldId -cmatch $idPattern -and $oldId -cne $id -and
                    [string]::CompareOrdinal($oldId.Substring(0,16),$cutoff) -lt 0) {
                    Run 'aws.exe' ($awsArgs + @('s3api','delete-object','--bucket',$S3Bucket,'--key',$key)) | Out-Null
                }
            }
        }
    }
    if ($RetentionDays -gt 0) {
        $allowed = $files + @('compose.yaml','application.env','SHA256SUMS')
        foreach ($old in (Get-ChildItem -LiteralPath $root -Directory -Force)) {
            if ($old.Name -cnotmatch $idPattern -or $old.Name -ceq $id -or
                [string]::CompareOrdinal($old.Name.Substring(0,16),$cutoff) -ge 0 -or
                $old.Parent.FullName -ne $root -or ($old.Attributes -band [IO.FileAttributes]::ReparsePoint) -or
                !(Test-Path -LiteralPath (Join-Path $old.FullName 'SHA256SUMS') -PathType Leaf)) { continue }
            $entries = @(Get-ChildItem -LiteralPath $old.FullName -Force)
            if ($entries | Where-Object { $_.PSIsContainer -or ($_.Attributes -band [IO.FileAttributes]::ReparsePoint) -or $allowed -cnotcontains $_.Name }) { continue }
            foreach ($entry in $entries) { [IO.File]::Delete($entry.FullName) }
            [IO.Directory]::Delete($old.FullName,$false)
        }
    }
} finally { $lock.Dispose() }
