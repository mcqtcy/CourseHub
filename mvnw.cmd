@echo off
rem CourseHub Maven wrapper: MAVEN_CMD / PATH / MAVEN_HOME / IDEA_HOME / IntelliJ bundled Maven
setlocal EnableDelayedExpansion
set "MVN="
if defined MAVEN_CMD if exist "%MAVEN_CMD%" set "MVN=%MAVEN_CMD%"
if not defined MVN (
    where mvn >nul 2>nul
    if not errorlevel 1 set "MVN=mvn"
)
if not defined MVN if defined MAVEN_HOME if exist "%MAVEN_HOME%\bin\mvn.cmd" set "MVN=%MAVEN_HOME%\bin\mvn.cmd"
if not defined MVN if defined IDEA_HOME if exist "%IDEA_HOME%\plugins\maven\lib\maven3\bin\mvn.cmd" set "MVN=%IDEA_HOME%\plugins\maven\lib\maven3\bin\mvn.cmd"
if not defined MVN call :find_idea
if not defined MVN (
    echo Maven not found. Set MAVEN_CMD=path\to\mvn.cmd or MAVEN_HOME or IDEA_HOME, or add mvn to PATH.
    exit /b 1
)
call "%MVN%" %*
exit /b %errorlevel%

:find_idea
set "MVNF=%TEMP%\coursehub_mvn_%RANDOM%.txt"
powershell -NoProfile -Command "$rs=@($env:ProgramFiles,'C:\idea','D:\idea','E:\idea','D:\Program Files\JetBrains');foreach($r in $rs){if(Test-Path -LiteralPath $r){$f=Get-ChildItem -LiteralPath $r -Filter mvn.cmd -Recurse -File -ErrorAction SilentlyContinue | Where-Object {$_.FullName -like '*maven3*'} | Select-Object -First 1;if($f){$f.FullName;break}}}" > "%MVNF%" 2>nul
if exist "%MVNF%" set /p MVN=<"%MVNF%"
if exist "%MVNF%" del "%MVNF%" 2>nul
exit /b 0
