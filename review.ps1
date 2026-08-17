$ErrorActionPreference = "Stop"

Write-Host "Fairy Ring Organizer - local review checks"
Write-Host "Running Gradle clean reviewCheck..."

gradle --no-daemon clean reviewCheck

if ($LASTEXITCODE -ne 0) {
    throw "reviewCheck failed with exit code $LASTEXITCODE"
}

Write-Host ""
Write-Host "Automated checks passed."
Write-Host "Next: run the live checklist in MANUAL_TEST_CHECKLIST.md"
