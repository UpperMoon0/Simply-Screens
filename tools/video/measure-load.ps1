param([string]$Ffmpeg = (Get-Command ffmpeg -ErrorAction Stop).Source)
$ErrorActionPreference = 'Stop'
Push-Location (Resolve-Path "$PSScriptRoot/../..")
try {
    $dir = "build/load-$([guid]::NewGuid())"
    New-Item -ItemType Directory -Path $dir | Out-Null
    $classes = 'common/build/classes/java/main'
    javac -encoding UTF-8 -cp $classes -d $dir tools/video/DisplayLoad.java
    if ($LASTEXITCODE) { throw 'Build the common classes first' }
    $clips = foreach ($i in 1..32) {
        $path = "$dir/clip$i.mp4"
        & $Ffmpeg -v error -f lavfi -i 'testsrc2=size=320x180:rate=24:duration=3' -vf "hue=h=$($i*11)" -threads 2 -pix_fmt yuv420p $path
        if ($LASTEXITCODE) { throw "Fixture $i failed" }
        $path
    }
    java -Xmx512m -cp "$dir$([IO.Path]::PathSeparator)$classes" com.nstut.simplyscreens.helpers.DisplayLoad $Ffmpeg @clips
    if ($LASTEXITCODE) { throw 'Load probe failed' }
} finally {
    Pop-Location
}
