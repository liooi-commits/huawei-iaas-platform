@REM Licensed to the Apache Software Foundation (ASF) under one
@REM or more contributor license agreements.
@echo off
setlocal EnableDelayedExpansion

set "MVNW_VERBOSE=false"
set "MAVEN_PROJECTBASEDIR=%~dp0"
if "%MAVEN_PROJECTBASEDIR:~-1%"=="\" set "MAVEN_PROJECTBASEDIR=%MAVEN_PROJECTBASEDIR:~0,-1%"

set "WRAPPER_PROPS=%MAVEN_PROJECTBASEDIR%\.mvn\wrapper\maven-wrapper.properties"
if not exist "%WRAPPER_PROPS%" (
  echo Error: Cannot find %WRAPPER_PROPS% >&2
  exit /b 1
)

for /f "usebackq tokens=1,* delims==" %%A in ("%WRAPPER_PROPS%") do (
  if "%%A"=="distributionUrl" set "DISTRIBUTION_URL=%%B"
)

if "%DISTRIBUTION_URL%"=="" (
  echo Error: distributionUrl not found in %WRAPPER_PROPS% >&2
  exit /b 1
)

for %%F in ("%DISTRIBUTION_URL%") do set "DIST_FILENAME=%%~nxF"
set "DIST_DIRNAME=%DIST_FILENAME:.zip=%"
set "M2_WRAPPER_HOME=%USERPROFILE%\.m2\wrapper\dists\%DIST_DIRNAME%"
set "MVN_CMD=%M2_WRAPPER_HOME%\apache-maven-3.9.9\bin\mvn.cmd"

if not exist "%MVN_CMD%" (
  echo Downloading Maven from %DISTRIBUTION_URL% ...
  if not exist "%M2_WRAPPER_HOME%" mkdir "%M2_WRAPPER_HOME%"
  set "ZIP_FILE=%M2_WRAPPER_HOME%\%DIST_FILENAME%"
  powershell -NoProfile -ExecutionPolicy Bypass -Command "[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12; Invoke-WebRequest -Uri '%DISTRIBUTION_URL%' -OutFile '!ZIP_FILE!'; Expand-Archive -Path '!ZIP_FILE!' -DestinationPath '%M2_WRAPPER_HOME%' -Force; Remove-Item '!ZIP_FILE!' -Force"
  if errorlevel 1 (
    echo Error: Failed to download or extract Maven. >&2
    exit /b 1
  )
)

call "%MVN_CMD%" %*
exit /b %ERRORLEVEL%
