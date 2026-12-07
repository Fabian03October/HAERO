@echo off
rem SICOMED: actualizacion automatica desde GitHub. Un acceso directo a este archivo va en la carpeta Inicio de Windows
rem (Win+R, shell:startup) para que arranque al entrar al servidor. Deja esta ventana abierta (minimizada).
title SICOMED - actualizacion automatica
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0actualizar-sicomed.ps1"
