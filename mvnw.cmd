@echo off
setlocal enabledelayedexpansion

set "MAVEN_VERSION=3.9.9"
set "MAVEN_ZIP_URL=https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/%MAVEN_VERSION%/apache-maven-%MAVEN_VERSION%-bin.zip"
set "WRAPPER_DISTS=%USERPROFILE%\.m2\wrapper\dists\apache-maven-%MAVEN_VERSION%"
set "MAVEN_HOME=%WRAPPER_DISTS%\apache-maven-%MAVEN_VERSION%"
set "MVN_CMD=%MAVEN_HOME%\bin\mvn.cmd"

if not exist "%MVN_CMD%" (
    echo [DIGIYAC mvnw] Bootstrapping Apache Maven %MAVEN_VERSION%...
    powershell -NoProfile -ExecutionPolicy Bypass -Command ^
      "$ErrorActionPreference = 'Stop'; " ^
      "$dir = '%WRAPPER_DISTS%'; " ^
      "New-Item -ItemType Directory -Force -Path $dir | Out-Null; " ^
      "$zip = Join-Path $dir 'maven.zip'; " ^
      "Invoke-WebRequest -Uri '%MAVEN_ZIP_URL%' -OutFile $zip; " ^
      "Expand-Archive -Path $zip -DestinationPath $dir -Force; " ^
      "Remove-Item $zip -Force"
    if errorlevel 1 (
        echo [DIGIYAC mvnw] Failed to bootstrap Maven %MAVEN_VERSION%.
        exit /b 1
    )
)

call "%MVN_CMD%" %*
exit /b %errorlevel%
