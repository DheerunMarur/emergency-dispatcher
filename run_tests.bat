@echo off
REM Compiles and runs every test that is safe to run on the project folder.
REM Run from the EmergencyDispatcher folder:  run_tests.bat
REM Double-clicking also works: the window stays open at the end.
REM PreemptionManagerTest is NOT included: it changes hospital.db, so run it only on a copy.

if exist out rmdir /s /q out
if exist test_results.txt del test_results.txt
call :main > test_results.txt 2>&1
type test_results.txt
echo.
echo Full output also saved to test_results.txt
pause
exit /b 0

:main
mkdir out

echo ===== COMPILE =====
javac -d out -cp lib\sqlite-jdbc.jar -sourcepath src src\hospital\model\PriorityQueueManagerTest.java src\hospital\service\DoctorBoardTest.java src\hospital\service\MatchResultTest.java src\hospital\service\ResourceMatcherTest.java
if errorlevel 1 (
    echo COMPILE FAILED - fix the errors above, then run again.
    exit /b 1
)
echo Compile OK
echo.

echo ===== PriorityQueueManagerTest =====
java -cp out;lib\sqlite-jdbc.jar hospital.model.PriorityQueueManagerTest
echo.

echo ===== DoctorBoardTest =====
java -cp out;lib\sqlite-jdbc.jar hospital.service.DoctorBoardTest
echo.

echo ===== MatchResultTest =====
java -cp out;lib\sqlite-jdbc.jar hospital.service.MatchResultTest
echo.

echo ===== ResourceMatcherTest (reads hospital.db only) =====
java -cp out;lib\sqlite-jdbc.jar hospital.service.ResourceMatcherTest
echo.

echo ===== DONE =====
