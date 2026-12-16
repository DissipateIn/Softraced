@echo off
setlocal
set VERSION=8.8
set SHA256=a4b4158601f8636cdeeab09bd76afb640030bb5b144aafe261a5e8af027dc612
if not defined GRADLE_USER_HOME set "GRADLE_USER_HOME=%USERPROFILE%\.gradle"
set "ZIP=%GRADLE_USER_HOME%\wrapper\dists\gradle-%VERSION%-bin.zip"
set "GRADLE=%GRADLE_USER_HOME%\wrapper\dists\gradle-%VERSION%\bin\gradle.bat"
if not exist "%GRADLE%" (
  mkdir "%GRADLE_USER_HOME%\wrapper\dists" 2>nul
  powershell -NoProfile -ExecutionPolicy Bypass -Command "$p='%ZIP%'; Invoke-WebRequest 'https://services.gradle.org/distributions/gradle-%VERSION%-bin.zip' -OutFile $p"
  powershell -NoProfile -ExecutionPolicy Bypass -Command "$h=(Get-FileHash '%ZIP%' -Algorithm SHA256).Hash.ToLower(); if ($h -ne '%SHA256%') { throw 'Gradle distribution checksum mismatch' }"
  powershell -NoProfile -ExecutionPolicy Bypass -Command "Expand-Archive -Force '%ZIP%' '%GRADLE_USER_HOME%\wrapper\dists'"
)
call "%GRADLE%" --no-daemon %*
