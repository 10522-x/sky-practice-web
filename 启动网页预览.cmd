@echo off
cd /d "%~dp0"
start "" "http://127.0.0.1:8787"
"%~dp0runtime\node.exe" "%~dp0preview.mjs"
pause
