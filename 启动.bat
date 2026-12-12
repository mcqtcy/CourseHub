@echo off
cd /d "%~dp0"
setlocal

if "%~1"=="check" goto :check

java -version >nul 2>&1
if errorlevel 1 goto :nojava

set "MYSQL=C:/Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe"
if not exist "%MYSQL%" goto :dbcheck
"%MYSQL%" -uroot -proot -e "SHOW DATABASES LIKE 'course_sys'" 2>nul | "%WINDIR%\System32\find.exe" /i "course_sys" >nul
if errorlevel 1 goto :nodatabase

:dbcheck
set "MVN=D:/idea/IntelliJ IDEA 2022.2.5\plugins\maven\lib\maven3\bin\mvn.cmd"
if not exist "%MVN%" set "MVN=mvn"

echo Starting CourseHub on port 8080
echo Open http://localhost:8080   login: admin / 123456
echo Stop: Ctrl+C
"%MVN%" -o spring-boot:run
goto :end

:check
java -version
set "MVN=D:/idea/IntelliJ IDEA 2022.2.5\plugins\maven\lib\maven3\bin\mvn.cmd"
if not exist "%MVN%" set "MVN=mvn"
echo Maven: %MVN%
if exist "C:/Program Files/MySQL/MySQL Server 8.0/bin/mysql.exe" (
    "C:/Program Files/MySQL/MySQL Server 8.0/bin/mysql.exe" -uroot -proot -e "SHOW DATABASES LIKE 'course_sys'" 2>nul
) else (
    echo MySQL client not found at default path
)
pause
exit /b 0

:nojava
echo Java 17+ not found.
pause
exit /b 1

:nodatabase
echo Database course_sys not found. Create it with:
echo   "C:/Program Files/MySQL/MySQL Server 8.0/bin/mysql.exe" -uroot -p ^< sql\course_sys.sql
pause
exit /b 1

:end
pause
