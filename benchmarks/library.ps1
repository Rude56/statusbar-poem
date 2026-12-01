param([string]$JsonJar, [ValidateRange(1,20)][int]$Runs=3)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$gradle = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { Join-Path $HOME '.gradle' }
if (!$JsonJar) {
    $cache = Join-Path $gradle 'caches/modules-2/files-2.1/org.json/json/20240303'
    $JsonJar = (Get-ChildItem -LiteralPath $cache -Recurse -Filter 'json-20240303.jar' | Select-Object -First 1).FullName
}
if (!$JsonJar -or !(Test-Path -LiteralPath $JsonJar)) { throw 'Pass -JsonJar pointing to the JUnit org.json 20240303 jar.' }
$JsonJar = (Resolve-Path -LiteralPath $JsonJar).Path
$out = Join-Path $root 'app/build/desktop-library-benchmark'
$classes = New-Item -ItemType Directory -Force (Join-Path $out 'classes')
$javac = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/javac' } else { 'javac' }
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java' } else { 'java' }
& $javac --release 21 -encoding UTF-8 -cp $JsonJar -sourcepath (Join-Path $root 'app/src/main/java') -d $classes.FullName (Join-Path $PSScriptRoot 'LibraryBenchmark.java')
if ($LASTEXITCODE) { throw 'Benchmark compilation failed.' }
$cp = $classes.FullName + [IO.Path]::PathSeparator + $JsonJar
'sampleMiB,poems,textBytes,configBytes,operation,ms,sampledExtraHeapMiB,sampledHeapMiB'
foreach ($size in 0,1,10) {
    $dir = New-Item -ItemType Directory -Force (Join-Path $out "sample-$size")
    $options = @('-Xms64m','-Xmx768m','-XX:+UseSerialGC','-cp',$cp,'io.github.rude56.poemstatus.LibraryBenchmark',$dir.FullName,$size)
    & $java @options prepare
    if ($LASTEXITCODE) { throw 'Fixture generation failed.' }
    & $java @options verify-failure
    if ($LASTEXITCODE) { throw 'Invalid input changed the last valid result.' }
    foreach ($op in 'import','first','unchanged') {
        for ($i = 0; $i -lt $Runs; $i++) {
            & $java @options $op
            if ($LASTEXITCODE) { throw "Benchmark or row verification failed: $size $op" }
        }
    }
}
