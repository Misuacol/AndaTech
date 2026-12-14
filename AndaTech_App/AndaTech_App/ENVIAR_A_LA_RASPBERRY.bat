@echo off
chcp 65001 >nul
title AndaTech - Instalar la pasarela en la Raspberry Pi
echo.
echo  ============================================================
echo   AndaTech - copia la carpeta raspberry_pi a la Raspberry Pi
echo   y la instala (Mosquitto, Python, servicio, QR y WiFi).
echo  ============================================================
echo.
echo  Antes: Raspberry encendida y en la misma red que este ordenador.
echo  Escribe tu usuario y el nombre de la Raspberry (los de Raspberry Pi Imager).
echo  Ejemplo: manu@raspigrupo2.local
echo.
set "PI="
set /p "PI=Usuario@raspberry: "
if "%PI%"=="" set "PI=pi@raspigrupo2.local"
echo.
echo  [1/2] Copiando raspberry_pi a %PI% ...  (te pedira la contrasena de la Raspberry)
scp -r "%~dp0raspberry_pi" %PI%:~/
if errorlevel 1 goto fallo
echo.
echo  [2/2] Instalando en la Raspberry ...
ssh -t %PI% "cd ~/raspberry_pi && bash instalar.sh"
if errorlevel 1 goto fallo
echo.
echo  Terminado. Ya puedes cerrar esta ventana.
pause
exit /b 0
:fallo
echo.
echo  Algo ha fallado: comprueba el usuario, el nombre y que la Raspberry esta encendida.
pause
exit /b 1
