@echo off
cd /d "%~dp0"
echo FlowPilot http://127.0.0.1:8097
if not exist "target\lib\spring-boot-3.4.2.jar" (
  call mvn spring-boot:run
) else (
  javac -encoding UTF-8 -cp "target/lib/*" -d target/classes src/main/java/flow/Engine.java src/main/java/flow/FlowPilot.java
  if errorlevel 1 goto end
  java -cp "src/main/resources;target/classes;target/lib/*" flow.FlowPilot
)
:end
pause
