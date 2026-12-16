@echo off
setlocal
set VERSION=9.9.0
set SHA256=0b00b0ffe07c4d4789c12d4935a44a7057d55774b7540bd4a3f76f336deb177a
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
