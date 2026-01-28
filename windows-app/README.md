# Class Monitor - Windows App

Aplikacija za praćenje korišćenja Windows računara tokom online časova.

## Instalacija

### Opcija 1: Pokretanje iz Python-a

1. Instalirajte Python 3.8+ sa https://python.org
2. Otvorite Command Prompt u ovom folderu
3. Pokrenite:
   ```
   pip install -r requirements.txt
   python app.py
   ```

### Opcija 2: Pravljenje .exe fajla

1. Pokrenite `build.bat`
2. Executable će biti u `dist/ClassMonitor.exe`

## Korišćenje

1. Pokrenite aplikaciju
2. Kliknite "Podesi uređaj"
3. Unesite adresu servera (npr. `http://192.168.0.15:3000`)
4. Unesite ID učenika (dobiće te od tutora)
5. Unesite roditeljski PIN i kliknite "Pokreni praćenje"

Aplikacija će pratiti:
- Sve browsere (Chrome, Firefox, Edge, Opera...)
- Desktop aplikacije (igrice, Discord, itd.)
- Vreme provedeno u svakoj aplikaciji

## Napomene

- Aplikacija radi u pozadini (system tray)
- Praćenje se automatski zaustavlja posle podešenog vremena
- Za zaustavljanje je potreban roditeljski PIN
