param([ValidateSet('info', 'validate', 'migrate')][string]$Action = 'info')

$ErrorActionPreference = 'Stop'

$previousUser = $env:DB_USERNAME
$previousPassword = $env:DB_PASSWORD
$previousUrl = $env:DB_URL
$previousInitSql = $env:FLYWAY_INIT_SQL
$previousServerAddress = $env:SERVER_ADDRESS
$previousResearchWrite = $env:LAB_RESEARCH_WRITE_ENABLED

try {
    . "$PSScriptRoot/dev-env.ps1" -Migration

    if ($env:DB_URL -ne 'jdbc:postgresql://192.168.250.10:5432/stlab?currentSchema=lab' -or
        $env:DB_USERNAME -ne 'stlab_migrator') {
        throw 'Development migration target does not match.'
    }

    if ([string]::IsNullOrWhiteSpace($env:DB_PASSWORD)) {
        throw 'Migration password is missing.'
    }

    $env:FLYWAY_INIT_SQL = 'SET ROLE stlab_owner'

    $maven = if ($env:STLAB_MAVEN_CMD) {
        $env:STLAB_MAVEN_CMD
    } else {
        'mvn.cmd'
    }

    & $maven -B -f "$PSScriptRoot/../backend/pom.xml" "flyway:$Action"

    if ($LASTEXITCODE -ne 0) {
        throw "Flyway $Action failed."
    }

} finally {
    $env:DB_USERNAME = $previousUser
    $env:DB_PASSWORD = $previousPassword
    $env:DB_URL = $previousUrl
    $env:FLYWAY_INIT_SQL = $previousInitSql
    $env:SERVER_ADDRESS = $previousServerAddress
    $env:LAB_RESEARCH_WRITE_ENABLED = $previousResearchWrite
}
