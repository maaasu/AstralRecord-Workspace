param(
    [switch]$Check,
    [switch]$IncludeLegacyPaper
)

$ErrorActionPreference = 'Stop'
$toolRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$repositoryRoot = Split-Path -Parent (Split-Path -Parent (Split-Path -Parent $toolRoot))
$project = Join-Path $toolRoot 'StatusCatalogCodegen.csproj'
$generatorArguments = @('--repo-root', $repositoryRoot)
if ($Check) {
    $generatorArguments += '--check'
}
if ($IncludeLegacyPaper) {
    $generatorArguments += '--include-legacy-paper'
}

& dotnet run --project $project --configuration Release -- @generatorArguments
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}
