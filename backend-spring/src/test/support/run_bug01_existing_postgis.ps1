$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../../..'))
Set-Location -LiteralPath $repoRoot
$containerName = 'codex-duplicate-validation-20261222-postgis-1'
$databaseName = 'smart_city_bug01_existing_it_20261223'
$expectedMarker = "$databaseName|codex-duplicate-validation-20261222"
$marker = docker exec $containerName psql -X -qAt -U duplicate_test -d $databaseName -v ON_ERROR_STOP=1 -c 'SELECT current_database(),run_id FROM test_guard.environment'
if ($LASTEXITCODE -ne 0 -or $marker -ne $expectedMarker) {
    throw 'BLOCKED: dedicated test database name/marker mismatch before Flyway'
}
Write-Output "Verified test target: $marker"
# Isolate this process from .env and inherited provider credentials. The generated
# signing key is only for these fixtures; never print or persist the JSON.
$env:SPRING_APPLICATION_JSON = @{
    spring = @{
        datasource = @{url="jdbc:postgresql://127.0.0.1:55439/$databaseName"; username='duplicate_test'; password=''}
        jpa = @{'open-in-view'=$false}
    }
    jwt = @{secret=([Guid]::NewGuid().ToString()+[Guid]::NewGuid().ToString()); 'expiration-minutes'=30}
    app = @{
        cors = @{'allowed-origins'=@('http://127.0.0.1')}
        files = @{'upload-dir'=(Join-Path $repoRoot 'backend-spring/target/bug01-existing-files'); 'max-upload-size'='10MB'}
        'image-quality' = @{enabled=$false; 'base-url'='http://127.0.0.1:9'; 'internal-api-key'=''; 'connect-timeout'='1s'; 'read-timeout'='1s'}
        'priority-ai' = @{enabled=$false; 'base-url'='http://127.0.0.1:9'; 'connect-timeout'='1s'; 'read-timeout'='1s'}
        'photo-review' = @{'base-url'='http://127.0.0.1:9'; 'internal-api-key'=''}
    }
} | ConvertTo-Json -Depth 6 -Compress
cmd /c 'mvn -o -Dmaven.repo.local=C:\Users\ADMIN\.m2\repository -f backend-spring/pom.xml -Ppostgis-integration -Dspring.config.location=classpath:/application-postgis-test.yml -Dit.test=OverseerAnalyticsQueryIT,PrioritySpatialFeatureRepositoryIT,TaskPhotoReviewIT,WorkflowIntegrityIT,DuplicateWorkflowIT failsafe:integration-test failsafe:verify > backend-spring\target\bug01-existing-postgis.log 2>&1'
$testExitCode = $LASTEXITCODE
Remove-Item Env:SPRING_APPLICATION_JSON
Write-Output "PostGIS Maven exit code: $testExitCode"
exit $testExitCode
