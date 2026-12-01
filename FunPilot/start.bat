@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist venv (
  echo Первый запуск: ставлю зависимости...
  python -m venv venv || (echo Установи Python 3.10+ с python.org и отметь "Add to PATH" & pause & exit /b 1)
  venv\Scripts\python -m pip install --upgrade pip
  venv\Scripts\pip install -r requirements.txt || (pause & exit /b 1)
)
start "" cmd /c "timeout /t 4 >nul & start http://127.0.0.1:8080"
venv\Scripts\python app.py %*
pause
