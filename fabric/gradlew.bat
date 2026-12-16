@echo off
setlocal
set VERSION=9.8.0
set SHA256=bafd5ce9cfaea0fbccfdc8439a1ac42fbd4cd9c89dc9a988228d8a2639a58e6c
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
