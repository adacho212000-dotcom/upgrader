# Upgrader (Purpur / Paper 1.21.1)

Item upgrader z własnym GUI: kółko z szansą, kręcąca się strzałka, wybór nagrody z listy.

## Budowanie
Potrzebujesz JDK 21 i Maven:
    mvn clean package
Gotowy plik: target/Upgrader.jar -> wrzuć do folderu plugins/.

## Resource pack (OBOWIĄZKOWY - bez niego GUI wygląda jak zwykła skrzynia)
Wrzuć UpgraderPack.zip na hosting z bezpośrednim linkiem (np. GitHub Releases, własny serwer WWW),
potem w server.properties:
    resource-pack=https://twoj-link/UpgraderPack.zip
    resource-pack-sha1=<sha1 podane przy paczce>
    require-resource-pack=true
Przy każdej zmianie paczki zmienia się sha1.

## Jak to działa
- Szansa = (suma wartości włożonych przedmiotów) / (wartość wybranego przedmiotu) * luck, max 95% (config: max-chance).
  Przykład: 3 deski dębowe po 5 + diament za 100 = 115. Cel za 400 => 28.75%.
- Luck x2 = dwa razy większa szansa, x4 = cztery razy itd.

## Komendy (admin: upgrader.admin)
/updadd <wartość>            - ustawia wartość przedmiotu trzymanego w ręce
/updadd <MATERIAŁ> <wartość> - to samo po nazwie, np. /updadd DIAMOND 100
/updel                       - usuwa przedmiot z ręki z listy
/updel <MATERIAŁ>            - usuwa po nazwie
/updlist                     - lista wartości
/upgrader                    - otwiera upgradera (upgrader.use, domyślnie wszyscy)
/upgrader bind | unbind      - patrzysz na blok: prawy klik w niego otwiera upgradera (kucanie omija)
/upgrader luck <gracz> <x>   - ustawia luck (1 = reset)
/upgrader reload

## Luck
Brany jest największy z: permisji upgrader.luck.<liczba> (np. upgrader.luck.2, upgrader.luck.4 - działa z LuckPerms),
komendy /upgrader luck oraz opcjonalnego placeholdera (config: luck.placeholder, wymaga PlaceholderAPI).

## Zabezpieczenia przed dupem
- Przedmioty są zabierane w momencie kliknięcia UPGRADE, zanim ruszy animacja.
- Wynik jest losowany od razu, nagroda zapisana w danych gracza; zamknięcie okna, wyjście z serwera,
  crash albo restart nie gubi ani nie powiela nagrody (odbierze ją przy wejściu).
- W trakcie animacji klikanie i przeciąganie jest zablokowane.
- Blokada: shift-click z top-inventory, double-click, hotkeye, przeciąganie na sloty dekoracyjne, creative.
- Do upgradera wchodzą tylko przedmioty z wartością (domyślnie tylko "czyste", bez nazw/enchantów).
