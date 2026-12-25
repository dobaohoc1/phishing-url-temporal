@echo off
setlocal
pushd "%~dp0.."
if not defined PHISH_PYTHON if exist "%CD%\.runtime\python313\python.exe" set "PHISH_PYTHON=%CD%\.runtime\python313\python.exe"
if not defined PHISH_PYTHON set "PHISH_PYTHON=python"
if not defined PHISH_DEVICE set "PHISH_DEVICE=cpu"
set "OMP_NUM_THREADS=1"
set "OPENBLAS_NUM_THREADS=1"
set "MKL_NUM_THREADS=1"
set "KMP_DUPLICATE_LIB_OK=TRUE"
set "PYTHONPATH=%CD%\src"

"%PHISH_PYTHON%" -u -m phishing_dl.experiments --device "%PHISH_DEVICE%" || goto :failed
node scripts\brand.mjs || goto :failed
node scripts\xai.mjs runs\main_hybrid_s42 reports\xai_strict_metrics.json || goto :failed
node scripts\domain_ci.mjs || goto :failed
node scripts\rule_baseline.mjs || goto :failed
"%PHISH_PYTHON%" -m phishing_dl.paper_eval || goto :failed
popd
exit /b 0

:failed
popd
exit /b 1
