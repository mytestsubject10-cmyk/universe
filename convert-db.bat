@echo off
REM ====================================================================
REM  convert-db.bat  --  turns project.sql (PG18 binary dump) into
REM  railway_schema.sql (plain SQL that Railway can load).
REM  Just double-click this file, or run it from a terminal.
REM ====================================================================
setlocal enabledelayedexpansion
cd /d "%~dp0"

echo.
echo === UniVerse database converter ===
echo Looking for PostgreSQL 18's pg_restore...

set "PGR="
REM Try pg_restore on PATH first
where pg_restore >nul 2>nul && set "PGR=pg_restore"

REM Fall back to the standard Windows install location for PG18..PG16
if not defined PGR (
  for %%V in (18 17 16) do (
    if not defined PGR if exist "C:\Program Files\PostgreSQL\%%V\bin\pg_restore.exe" (
      set "PGR=C:\Program Files\PostgreSQL\%%V\bin\pg_restore.exe"
    )
  )
)

if not defined PGR (
  echo.
  echo ERROR: Could not find pg_restore. Make sure PostgreSQL 18 is installed,
  echo        then either add its bin folder to PATH or edit this script.
  pause
  exit /b 1
)

echo Found: !PGR!
echo Converting project.sql -^> railway_schema.sql ...
"!PGR!" --no-owner --no-privileges --no-acl -f railway_schema.sql project.sql
if errorlevel 1 (
  echo.
  echo ERROR: conversion failed. If it says "unsupported version", your
  echo        pg_restore is older than the dump. Install PostgreSQL 18.
  pause
  exit /b 1
)

echo.
echo SUCCESS. Created railway_schema.sql
echo Quick check (should mention CREATE SCHEMA uni_sys, NO CREATE DATABASE):
findstr /C:"CREATE SCHEMA uni_sys" railway_schema.sql >nul && echo   [ok] schema present
findstr /C:"CREATE DATABASE" railway_schema.sql >nul && echo   [warn] CREATE DATABASE found - remove that line before loading || echo   [ok] no CREATE DATABASE line
echo.
echo You can now load railway_schema.sql into Railway (see Step 4 in DEPLOYMENT_GUIDE.md).
pause
