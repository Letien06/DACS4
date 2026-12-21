param([string]$Bin = $env:SAFECHAT_MYSQL_BIN)
$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$dir = Join-Path $root 'data/mysql-local'
if (!$Bin) {
    $exe = Get-ChildItem "$env:ProgramFiles\MySQL\MySQL Server *\bin\mysqld.exe" |
        Sort-Object FullName -Descending | Select-Object -First 1
    if (!$exe) { throw 'Install MySQL Server or set SAFECHAT_MYSQL_BIN.' }
    $Bin = $exe.Directory.FullName
}
$mysqld = Join-Path $Bin 'mysqld.exe'
$client = Join-Path $Bin 'mysql.exe'
$defaults = Join-Path $dir 'server.ini'
$bootstrap = Join-Path $dir 'bootstrap.local'
$admin = Join-Path $dir 'admin.local'
$app = Join-Path $dir 'client.local'
function New-SafeChatPassword {
    $bytes = New-Object byte[] 32
    $random = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $random.GetBytes($bytes) } finally { $random.Dispose() }
    return [BitConverter]::ToString($bytes).Replace('-','').ToLowerInvariant()
}
function Test-SafeChatDatabase {
    if (!(Test-Path -LiteralPath $app)) { return $false }
    $ErrorActionPreference = "Continue"
    $result = & $client "--defaults-file=$app" --connect-timeout=2 -N -B -e 'SELECT DATABASE()' 2>$null
    return ($LASTEXITCODE -eq 0 -and $result -eq 'safechat')
}
if (Test-SafeChatDatabase) { return }
if ([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains 3316) {
    throw 'Port 3316 is in use or SafeChat authentication failed.'
}
if (!(Test-Path -LiteralPath $dir)) {
    New-Item -Path $dir -ItemType Directory | Out-Null
    $owner = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    & icacls.exe $dir /inheritance:r /grant:r "*$($owner):(OI)(CI)F" '*S-1-5-18:(OI)(CI)F' | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Unable to protect local MySQL files.' }
    $dataPath = $dir.Replace('\','/')
    $install = (Split-Path $Bin -Parent).Replace('\','/')
    @"
[mysqld]
basedir=$install
datadir=$dataPath/db
log-error=$dataPath/mysql.err
pid-file=$dataPath/server.pid
bind-address=127.0.0.1
port=3316
mysqlx=OFF
skip-log-bin
innodb-buffer-pool-size=64M
character-set-server=utf8mb4
collation-server=utf8mb4_0900_bin
"@ | Set-Content -LiteralPath $defaults -Encoding ASCII
    $rootSecret = New-SafeChatPassword
    $appSecret = New-SafeChatPassword
    $settings = @"
[client]
protocol=TCP
host=127.0.0.1
port=3316
default-character-set=utf8mb4
"@
    @($settings,'user=root',"password=$rootSecret") | Set-Content -LiteralPath $admin -Encoding ASCII
    @($settings,'user=safechat_user',"password=$appSecret",'database=safechat') | Set-Content -LiteralPath $app -Encoding ASCII
    @"
ALTER USER 'root'@'localhost' IDENTIFIED BY '$rootSecret';
CREATE DATABASE IF NOT EXISTS safechat CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
CREATE USER IF NOT EXISTS 'safechat_user'@'localhost' IDENTIFIED BY '$appSecret';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, INDEX, REFERENCES ON safechat.* TO 'safechat_user'@'localhost';
"@ | Set-Content -LiteralPath $bootstrap -Encoding ASCII
    & $mysqld "--defaults-file=$defaults" --initialize-insecure
    if ($LASTEXITCODE -ne 0) { throw "MySQL initialization failed. See $dir/mysql.err" }
}
if (!(Test-Path -LiteralPath $defaults) -or !(Test-Path -LiteralPath $app)) { throw 'Incomplete MySQL directory. Check the local files before restarting.' }
$options = @("--defaults-file=""$defaults""")
if (Test-Path -LiteralPath $bootstrap) { $options += "--init-file=""$bootstrap""" }
$process = Start-Process -FilePath $mysqld -ArgumentList $options -WindowStyle Hidden -PassThru
for ($attempt=0; $attempt -lt 45; $attempt++) {
    Start-Sleep -Milliseconds 600
    if ($process.HasExited) { break }
    if (Test-SafeChatDatabase) {
        if (Test-Path -LiteralPath $bootstrap) { Remove-Item -LiteralPath $bootstrap }
        Write-Output 'MySQL ready: 127.0.0.1:3316/safechat'
        return
    }
}
throw "SafeChat MySQL failed to start. See $dir/mysql.err"
