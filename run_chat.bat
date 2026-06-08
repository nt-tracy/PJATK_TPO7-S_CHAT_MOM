@echo off
cls

echo [1/2] Resetowanie i uruchamianie brokera RabbitMQ...
:: Wymuszamy usuniecie kontenera, jesli gdzies wisi w tle (wyciszamy blad, jesli go nie ma)
docker rm -f rabbit-chat >nul 2>&1

:: Spokojnie stawiamy kontener od nowa
docker run -d --name rabbit-chat -p 5672:5672 -p 15672:15672 rabbitmq:3-management

echo Czekam 10 sekund na pelne zainicjalizowanie brokera...
ping 127.0.0.1 -n 11 > nul

echo.
echo [2/2] Uruchamianie klientów czatu...

:: Bezpieczne uruchomienie bez skomplikowanych blokow IF, ktore moga crashowac CMD
echo Uruchamianie Użytkownika 1...
start java -cp target/chat-local-1.0-SNAPSHOT.jar zad1.LocalChatApp

echo Uruchamianie Użytkownika 2...
start java -cp target/chat-local-1.0-SNAPSHOT.jar zad1.LocalChatApp
echo.
echo Gotowe! Mozesz testowac aplikacje.
pause