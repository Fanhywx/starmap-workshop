@echo off
cd /d "%~dp0"
if not exist build\classes mkdir build\classes
if not exist release\lib mkdir release\lib
del /q build\classes\*.class 2>nul
dir /s /b src\*.java > build\sources.txt
javac -encoding UTF-8 -cp lib\json.jar -d build\classes @build\sources.txt
if errorlevel 1 exit /b 1
copy /y lib\json.jar release\lib\json.jar >nul
jar cfm release\MapMaker.jar manifest.txt -C build\classes .
echo built: release\MapMaker.jar
