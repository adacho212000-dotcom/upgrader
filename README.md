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
/upgrader giveupgrade [gracz] [ilość] - daje Ulepszenie Upgradera
/upgrader top | stats [gracz]        - topka i statystyki losowań
/upgrader reload

## Luck
To zwykłe szczęście z Minecrafta (atrybut Luck). Domyślnie mnożnik = wartość Luck: Luck 2 = x2 szansy, Luck 4 = x4.
Ustawisz je np. efektem: /effect give <gracz> luck 999999 1   (Luck II = +2)
albo na stałe: /attribute <gracz> minecraft:luck base set 4
Formułę zmienisz w config.yml (luck.formula: value / plus-one).

## Sloty i ulepszenie
Na start gracz ma 1 slot. Pozostałe 5 to bariery. /upgrader giveupgrade [gracz] [ilość] daje Nether Star
"Ulepszenie Upgradera" - prawy klik odblokowuje wszystkie sloty na stałe.

## Topka
Każde losowanie jest liczone (stats.yml). /upgrader top - top 10, /upgrader stats [gracz].

## Zabezpieczenia przed dupem
- Przedmioty są zabierane w momencie kliknięcia UPGRADE, zanim ruszy animacja.
- Wynik jest losowany od razu, nagroda zapisana w danych gracza; zamknięcie okna, wyjście z serwera,
  crash albo restart nie gubi ani nie powiela nagrody (odbierze ją przy wejściu).
- W trakcie animacji klikanie i przeciąganie jest zablokowane.
- Blokada: shift-click z top-inventory, double-click, hotkeye, przeciąganie na sloty dekoracyjne, creative.
- Do upgradera wchodzą tylko przedmioty z wartością (domyślnie tylko "czyste", bez nazw/enchantów).

## Klucze i przedmioty z nazwą (np. GetCase)
Wartość dostaje konkretny przedmiot, który trzymasz w ręce (nazwa, lore, dane): /updadd <wartość>.
Do upgradera wejdą tylko takie same przedmioty, a po wygranej dostajesz dokładnie ten przedmiot.
/upgrader upgrade del <gracz> - zabiera graczowi odblokowane sloty (add - odblokowuje).

## Nadzór anticheatów (Shard + Grim)
/acwatch [top|info <gracz>|clear <gracz>] (upgrader.watch) - ranking podejrzanych z ostatnich 10 minut.
Flagi Grima plugin odbiera sam (zdarzenie FlagEvent). Shard przekazuje flagi komendą konsoli
`upgrader flag shard <player> <check_name>` ustawioną w jego punishments.yml.
Ban: watch.ban w config.yml (domyślnie wyłączony = tryb podglądu).

## Przedmioty eventowe
/eventitem give <cobweb|box|upgrade> [gracz] [ilość]
- Granat Pajęczyna (śnieżka): rzut -> w miejscu uderzenia pajęczyny, po 60 s wszystko wraca.
- Insta Box (odłamek pryzmarynu): prawy klik -> obsydianowy box wokół gracza, po 60 s wraca.
- upgrade = Ulepszenie Upgradera (z nową teksturą).
Czas, promień, cooldown i materiał boxa: config.yml -> events.
Tymczasowe bloki są zapisywane na dysku (tempblocks.yml) - po restarcie/crashu wszystko wraca do normy.

## Strefy zakazu (selektor)
/strefa wand                              - daje Selektor stref (lewy klik = pozycja 1, prawy = pozycja 2)
/strefa create <nazwa> [cobweb|box|all] [fullheight]
/strefa delete <nazwa> | list | info
W strefie wskazane przedmioty nie działają (granat nie stawia pajęczyn, box się nie stawia).

## Diagnostyka flag
/acwatch status - ile flag odebrano od startu (Shard / Grim) i kiedy była ostatnia.
config.yml: watch.debug: true - każda flaga trafia też do konsoli.
Insta Box: events.box.inner-size / inner-height (domyślnie wnętrze 3x3x3).

## Anty Pajęczyna
/eventitem give anticobweb - prawy klik usuwa pajęczyny w obszarze 3x3x3 wokół gracza (granatowe wracają do poprzedniego stanu,
zwykłe znikają bez dropu). Ma cooldown i jest jednorazowy. Ustawienia: config.yml -> events.anti-cobweb.

## Placeholdery (PlaceholderAPI) i ranking w ajLeaderboards
%upgrader_rolls%, %upgrader_wins%, %upgrader_top_<n>_name%, %upgrader_top_<n>_rolls%, %upgrader_top_<n>_wins%
Test: /papi parse me %upgrader_rolls%
ajLeaderboards: /ajlb add upgrader_rolls  (bez znaków %)
