$ErrorActionPreference = 'Stop'
$taskTools = 'C:/Users/goverclock/Documents/ChatGPT/Food/.tools'
$taskGradle = if ($env:MYRSS_GRADLE) { $env:MYRSS_GRADLE } else { Join-Path $taskTools 'gradle-8.11.1/bin/gradle.bat' }
$taskCache = if ($env:MYRSS_GRADLE_HOME) { $env:MYRSS_GRADLE_HOME } else { Join-Path $taskTools 'gradle-cache' }
$taskSdk = if ($env:MYRSS_SDK) { $env:MYRSS_SDK } else { Join-Path $taskTools 'sdk' }
if (!(Test-Path -LiteralPath $taskGradle)) { throw 'Set MYRSS_GRADLE to an installed Gradle 8.11.1 executable.' }
if (!(Test-Path -LiteralPath $taskSdk)) { throw 'Set MYRSS_SDK to Android SDK 35.' }
Set-Content -LiteralPath (Join-Path $PSScriptRoot 'local.properties') -Value ('sdk.dir=' + $taskSdk.Replace('\','/')) -Encoding utf8
$env:JAVA_TOOL_OPTIONS = "-Djdk.net.unixdomain.tmpdir=$taskTools -Djava.io.tmpdir=$taskTools -Djava.net.preferIPv4Stack=true"
& $taskGradle --no-daemon --gradle-user-home $taskCache -p $PSScriptRoot assembleDebug testDebugUnitTest lintDebug
exit $LASTEXITCODE
