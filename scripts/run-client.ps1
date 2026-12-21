Set-Location (Join-Path $PSScriptRoot '..')
$clientLaunchApiKey = $env:OPENAI_API_KEY
try {
    Remove-Item Env:OPENAI_API_KEY -ErrorAction SilentlyContinue
    java '-Dfile.encoding=UTF-8' -jar 'client/target/client-1.0.0-SNAPSHOT-shaded.jar'
} finally {
    $env:OPENAI_API_KEY = $clientLaunchApiKey
}
