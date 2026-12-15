@echo off
cd /d "%~dp0"
setlocal EnableDelayedExpansion

if "%~1"=="check" goto :check

java -version >nul 2>&1
if errorlevel 1 goto :nojava

call :findmvn
if not defined MVN goto :nomaven

echo Starting CourseHub on port 8080
echo Open http://localhost:8080   default login: admin / 123456
echo Stop: Ctrl+C
echo DB: url/user/pass via DB_URL / DB_USER / DB_PASS env vars (default root/root at localhost:3306)
rem Decide offline vs online by probing local Maven cache, so Ctrl+C never triggers a restart.
"%MVN%" -o -q dependency:resolve >nul 2>nul
if errorlevel 1 (
    echo Local Maven cache incomplete, starting online to fetch dependencies...
    "%MVN%" spring-boot:run
) else (
    "%MVN%" -o spring-boot:run
)
goto :end

:findmvn
set "MVN="
if defined MAVEN_CMD (
    if exist "%MAVEN_CMD%" set "MVN=%MAVEN_CMD%"
    goto :findmvn_done
)
where mvn >nul 2>nul
if not errorlevel 1 (
    set "MVN=mvn"
    goto :findmvn_done
)
if defined MAVEN_HOME (
    if exist "%MAVEN_HOME%\bin\mvn.cmd" set "MVN=%MAVEN_HOME%\bin\mvn.cmd"
    if defined MVN goto :findmvn_done
)
if defined IDEA_HOME (
    if exist "%IDEA_HOME%\plugins\maven\lib\maven3\bin\mvn.cmd" set "MVN=%IDEA_HOME%\plugins\maven\lib\maven3\bin\mvn.cmd"
    if defined MVN goto :findmvn_done
)
rem Ask PowerShell to locate IntelliJ-bundled Maven; result via temp file
set "MVNF=%TEMP%\coursehub_mvn_%RANDOM%.txt"
powershell -NoProfile -Command "$rs=@($env:ProgramFiles,'C:\idea','D:\idea','E:\idea','D:\Program Files\JetBrains');foreach($r in $rs){if(Test-Path -LiteralPath $r){$f=Get-ChildItem -LiteralPath $r -Filter mvn.cmd -Recurse -File -ErrorAction SilentlyContinue | Where-Object {$_.FullName -like '*maven3*'} | Select-Object -First 1;if($f){$f.FullName;break}}}" > "%MVNF%" 2>nul
if exist "%MVNF%" set /p MVN=<"%MVNF%"
if exist "%MVNF%" del "%MVNF%" 2>nul
:findmvn_done
goto :eof

:check
java -version
call :findmvn
echo Maven: %MVN%
set "U=%DB_USER%"
if not defined U set "U=root"
set "P=%DB_PASS%"
if not defined P set "P=root"
echo DB account: %U%/%P%  (override with DB_USER / DB_PASS env vars)
echo To change DB: edit src/main/resources/application.yml
pause
exit /b 0

:nojava
echo Java 17+ not found on PATH. Install a JDK and add java to PATH.
pause
exit /b 1

:nomaven
echo Maven not found.
echo Set MAVEN_CMD=path\to\mvn.cmd or MAVEN_HOME or IDEA_HOME, or add mvn to PATH.
pause
exit /b 1

:end
pause
