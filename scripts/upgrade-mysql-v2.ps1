# Offline upgrade for a SafeChat v1 database without timeline data.
param(
    [Parameter(Mandatory=$true)][string]$Backup,
    [ValidatePattern('^safechat(_restore_[0-9a-f]{16})?$')][string]$Schema = 'safechat'
)
. "$PSScriptRoot/mysql-backup-common.ps1"
$source = (Resolve-Path -LiteralPath $Backup).Path.TrimEnd('\')
if (Compare-Object @(Get-Content -LiteralPath "$source/checksums.sha256" -Encoding UTF8) @(Get-ArchiveHashes $source)) {
    throw 'Backup checksum mismatch.'
}
function Invoke-UpgradeSql([string]$Sql) {
    $result = & "$mysqlBin/mysql.exe" "--defaults-file=$localDir/admin.local" -N -B "--database=$Schema" -e $Sql
    if ($LASTEXITCODE) { throw 'MySQL upgrade failed. Keep the backup for recovery.' }
    return $result
}
$lock = [IO.File]::Open("$project/data/.server.lock",'OpenOrCreate','ReadWrite','None')
try {
    $file = "$project/server/src/main/resources/mysql/schema.sql"
    $sql = [IO.File]::ReadAllText($file).Replace("`r`n","`n")
    $hash = [Security.Cryptography.SHA256]::Create()
    try { $checksum = [BitConverter]::ToString($hash.ComputeHash([Text.Encoding]::UTF8.GetBytes($sql))).Replace('-','').ToLowerInvariant() }
    finally { $hash.Dispose() }
    $version = Invoke-UpgradeSql "SELECT CONCAT(version, '/', checksum) FROM schema_migrations"
    if (@($version).Count -ne 1) { throw 'Unexpected schema metadata.' }
    if ($version -eq "2/$checksum") { Write-Output 'Already upgraded.'; return }
    if ($version -ne '1/5fc0c36607277b0169fa0217b1793d2b585e244ae9029b5356a5e791190fcfb2') {
        throw 'Unexpected database version.'
    }
    $inUse = Invoke-UpgradeSql @"
SELECT EXISTS(SELECT 1 FROM posts) OR EXISTS(SELECT 1 FROM comments)
    OR EXISTS(SELECT 1 FROM post_likes) OR EXISTS(SELECT 1 FROM media WHERE purpose='POST_IMAGE')
    OR EXISTS(SELECT 1 FROM reports WHERE target_type<>'USER')
    OR EXISTS(SELECT 1 FROM notifications WHERE post_id IS NOT NULL OR comment_id IS NOT NULL)
    OR EXISTS(SELECT 1 FROM media_bindings WHERE post_id IS NOT NULL OR slot<>0)
    OR EXISTS(SELECT 1 FROM outbox_events WHERE type REGEXP '^(POST|LIKE|COMMENT)_')
    OR EXISTS(SELECT 1 FROM idempotency_records WHERE operation REGEXP '^(POST|LIKE|COMMENT)_');
"@
    if ($inUse -ne '0') { throw 'This migration only removes empty legacy structures. No changes made.' }
    # Each MySQL ALTER commits independently. Version 2 is recorded last.
    Invoke-UpgradeSql @"
ALTER TABLE notifications DROP FOREIGN KEY notifications_ibfk_3, DROP FOREIGN KEY notifications_ibfk_4,
    DROP COLUMN post_id, DROP COLUMN comment_id;
ALTER TABLE media_bindings DROP FOREIGN KEY media_bindings_ibfk_3, DROP INDEX uq_post_image_slot,
    DROP CHECK media_bindings_chk_1, DROP CHECK media_bindings_chk_2, DROP COLUMN post_id, DROP COLUMN slot,
    ADD CHECK ((avatar_user_id IS NOT NULL)+(message_id IS NOT NULL)=1);
ALTER TABLE media DROP CHECK media_chk_1, ADD CHECK(purpose IN('AVATAR','CHAT_FILE'));
ALTER TABLE reports DROP CHECK reports_chk_1, ADD CHECK(target_type='USER');
DROP TABLE post_likes, comments;
DROP TABLE posts;
UPDATE schema_migrations SET version=2, checksum='$checksum', applied_at=ROUND(UNIX_TIMESTAMP(NOW(3))*1000)
WHERE version=1;
"@
    Write-Output "SafeChat schema v2 installed on $Schema"
} finally { $lock.Dispose() }
