package com.dlaczny.runningrhythms.domain

/** One part of the in-app guide: a title, a one-line summary and paragraphs (lines starting "• " are list items). */
data class GuideSection(val id: String, val title: String, val summary: String, val body: List<String>)

/**
 * How the app works, in English or Polish, for the in-app guide screen and for the AI. The numbers here
 * mirror the generator's constants; GuideTest checks the ones that matter.
 */
object Guide {
    /** The guide in [lang] (English by default). */
    fun sections(lang: Lang = Lang.EN): List<GuideSection> = if (lang == Lang.PL) pl else guideEn

    /** The English guide, kept for callers that do not care about the language. */
    val sections: List<GuideSection> get() = guideEn

    private val pl: List<GuideSection> = listOf(
        GuideSection(
            "idea", "Na czym to polega", "Ciągły trening od startu do startu.",
            listOf(
                "Running Rhythms układa plan biegowy pod Twoje starty i prowadzi Cię od jednego do następnego. Po starcie jest chwila luźniejszego biegania, potem przygotowania do kolejnego.",
                "Wszystko jest na telefonie: plan, biegi i ustawienia. Nie ma konta ani serwera. Garmin służy do pobierania biegów i formy oraz do wysyłania treningów na zegarek.",
                "Plan dostosowuje się do Ciebie w trzech miejscach: przy układaniu (Twoja forma i dni), przy każdej zmianie startów (przegenerowanie) i gdy przenosisz albo pomijasz trening.",
            ),
        ),
        GuideSection(
            "races", "Starty", "Na wynik albo treningowe. Plan buduje się pod te na wynik.",
            listOf(
                "W zakładce Starty trzymasz wszystkie swoje biegi: 5 km, 10 km, półmaraton i maraton. Każdy oznaczasz jako „na wynik” albo „treningowy”.",
                "• Na wynik: plan buduje formę pod ten start i kończy go taperem. Możesz podać cel czasowy jako plan minimum: gdy jest szybszy niż Twoja forma, trenujesz tempo celu, a gdy wolniejszy, tempo z formy.",
                "• Treningowy: bez osobnego przygotowania. Zastępuje długi bieg w swoim tygodniu. Kilka dni wcześniej (co najmniej 4) jest krótki akcent w tempie startowym (Race Pace Primer), ostatnie dni przed startem są spokojne, po starcie tylko spokojne bieganie. Tydzień po treningowym półmaratonie lub maratonie jest lżejszy.",
                "• Półmaraton treningowy biegniesz głównie w tempie maratońskim, a ostatnie 5 km w tempie półmaratonu, jeśli czujesz się dobrze. Maraton treningowy w tempie maratońskim. 5 i 10 km na tyle mocno, na ile masz ochotę.",
                "Plan obejmuje najwyżej 104 tygodnie (2 lata). Start dalej czeka na liście jako „poza planem” i wejdzie do planu przy przegenerowaniu, gdy będzie bliżej.",
                "W jednym tygodniu może być jeden start.",
            ),
        ),
        GuideSection(
            "regenerate", "Przegenerowanie planu", "Po każdej zmianie startów plan trzeba przeliczyć.",
            listOf(
                "Gdy dodasz, zmienisz albo usuniesz start, na dole pojawia się pasek „Przegeneruj”. Do czasu przeliczenia plan zostaje taki, jaki był.",
                "Przegenerowanie zmienia tylko dni od dziś. Wykonane biegi i historia zostają. Jeśli dzisiejszy trening jest już zrobiony, nowy plan zaczyna się od jutra.",
                "Treningi, które były już na zegarku, aplikacja usuwa z kalendarza Garmin i wysyła w ich miejsce nowe na te same dni.",
                "Tempa przy przegenerowaniu biorą się z Twojej obecnej formy w planie, nie z formy sprzed miesięcy.",
                "Gdy nie zostanie żaden nadchodzący start, aplikacja zaproponuje cel na poprawę: wybierasz dystans, a ona podsuwa czas ok. 2,5% szybszy od Twojego obecnego (np. półmaraton 1:45:00 → 1:42:30) z datą po 8–16 tygodniach przygotowań.",
            ),
        ),
        GuideSection(
            "cycle", "Fazy cyklu", "Baza, budowa, szczyt, taper, potem regeneracja.",
            listOf(
                "Każdy cykl pod start na wynik ma fazy:",
                "• Baza: spokojne bieganie, przebieżki, bieg równy i podbiegi raz w tygodniu (na zmianę trening podbiegowy i krótkie sprinty pod górę po spokojnym biegu). Ok. 40% tygodni przed taperem (25% w kolejnych cyklach, bo forma przechodzi z poprzedniego).",
                "• Budowa: dochodzą tempa progowe, interwały i tempo startowe. Podbiegi zostają jako krótkie sprinty co kilka tygodni.",
                "• Szczyt: ok. 20% tygodni, najbardziej specyficzne treningi pod dystans.",
                "• Taper: 5 km 1 tydzień, 10 km i półmaraton 2 tygodnie, maraton 3 tygodnie. Objętość spada, zostaje jeden krótki trening w tygodniu w tempie startowym.",
                "• Regeneracja po starcie, samo spokojne bieganie: po 10 km tydzień, po półmaratonie dwa, po maratonie trzy (pierwsze trzy dni bez biegania). Po 5 km od razu dalej. Gdy następny start jest blisko, regeneracja jest krótsza.",
            ),
        ),
        GuideSection(
            "volume", "Kilometraż", "Najwyżej +10% tygodniowo, co 4. tydzień lżej.",
            listOf(
                "Start od Twojego obecnego tygodniowego kilometrażu z kreatora (najmniej 10 km).",
                "• Każdy tydzień budowania to najwyżej +10% względem poprzedniego.",
                "• Co 4. tydzień jest lżejszy, ok. 80% objętości. Tygodnie liczę wstecz od taperu, więc trzy ostatnie mocne tygodnie nigdy nie są skrócone.",
                "• Szczyt zależy od dystansu i poziomu (Początkujący / Regularnie / Zaawansowany): 5 km 28/40/55 km, 10 km 32/45/65 km, półmaraton 38/52/72 km, maraton 42/50/80 km. Treningi w tygodniu sumują się do zaplanowanego kilometrażu.",
                "• Taper jako część szczytowej objętości: 5 km 60%; 10 km 70% i 55%; półmaraton 75% i 50%; maraton 80%, 65% i 45%.",
                "• Regeneracja: po 10 km 70%, po półmaratonie 60% i 80%, po maratonie 30%, 50% i 70%. Kolejny cykl zaczyna od 90% poziomu sprzed startu i wraca do pełnego.",
                "Długi bieg rośnie najwyżej o 10% i 1,5 km na tydzień. Nie przekracza połowy tygodnia (pod koniec przygotowań do maratonu 58%) ani ok. 3 godzin. Limit: 5 km 12 km, 10 km 16 km, półmaraton 21 km, maraton 32 km (ok. 30 km dla początkujących).",
                "Po urlopie lub przerwie pierwszy tydzień ma ok. 80% objętości i samo spokojne bieganie.",
            ),
        ),
        GuideSection(
            "paces", "Tempa i VDOT", "Wszystkie tempa wynikają z Twoich czasów.",
            listOf(
                "VDOT to wskaźnik formy trenera Jacka Danielsa: jedna liczba (zwykle 30–85) wyliczona z wyniku na dowolnym dystansie. Z niej wynikają wszystkie strefy tempa.",
                "• Spokojne (E), maratońskie (M), półmaratońskie, progowe (T), 10 km, 5 km, interwałowe (I) i szybkie odcinki (R).",
                "Aplikacja trzyma dwa źródła formy:",
                "• Szybkość, z wyniku na 5 lub 10 km: ustawia tempo progowe, 10 km, 5 km, interwały i odcinki.",
                "• Wytrzymałość, z półmaratonu lub maratonu: ustawia tempo spokojne, maratońskie i półmaratońskie.",
                "Jeśli podasz tylko jeden czas, drugie źródło liczę z tego samego VDOT. Dzięki temu szybkie 10 km nie zawyża tempa maratońskiego bez pokrycia w kilometrażu.",
                "Przez plan zakładam stały postęp: każdy tydzień budowania to +0,15 VDOT dla początkującego, +0,1 dla „Regularnie”, +0,06 dla zaawansowanego, łącznie najwyżej +4. Tempa lekko przyspieszają z tygodnia na tydzień.",
                "Cel czasowy to plan minimum. Jeśli jest szybszy niż Twoja forma, tempo startowe w tym cyklu to tempo celu. Jeśli Twoja forma już daje szybsze tempo, plan zostaje przy formie i nie zwalnia do celu. Pozostałe strefy zawsze liczę z formy.",
                "Ograniczenia: VDOT zakłada, że jesteś przygotowany do dystansu. Nie uwzględnia upału, przewyższeń ani zmęczenia, więc w takie dni biegnij na odczucie.",
                "Prognozy na ekranie Dziś: „dziś” to czas z obecnej formy, a „w dniu startu” to szacunek po wykonaniu planu. W maratonie biorę wolniejszy z dwóch wyników: VDOT albo wzoru Tandy (2011), który liczy czas z średniego kilometrażu i tempa z 8 tygodni przed startem. VDOT zakłada duży kilometraż, więc przy małej objętości byłby zbyt optymistyczny. Prognoza maratonu ma też przedział ±4%, bo oba wzory potrafią się pomylić o kilka–kilkanaście minut.",
            ),
        ),
        GuideSection(
            "level", "Poziom doświadczenia", "Zmienia objętość i ilość mocnych treningów, nie tempa.",
            listOf(
                "Kreator podpowiada poziom z Garmina: zaawansowany to średnio 50+ km i 5+ biegów w tygodniu, początkujący mniej niż 15 km albo mniej niż 2,5 biegu.",
                "• Szczyt kilometrażu: patrz „Kilometraż”.",
                "• Mocne treningi: początkujący najwyżej 1 w tygodniu, pozostali najwyżej 2. Długi bieg z szybszymi odcinkami liczy się jako mocny trening.",
                "• Długość akcentów zależy od kilometrażu tygodnia, więc rośnie razem z nim. U początkującego jest o 20% mniejsza.",
                "• U początkującego krótsza rozgrzewka (1,5 zamiast 2 km), najkrótszy bieg 3 zamiast 5 km i krótszy najdłuższy bieg do maratonu.",
                "Poziom nie zmienia temp: te zawsze wynikają z Twoich czasów.",
            ),
        ),
        GuideSection(
            "week", "Tydzień treningowy", "Mocne dni nie sąsiadują ze sobą, długi bieg w wybrany dzień.",
            listOf(
                "Wybierasz dni biegowe i dzień długiego biegu. Mocne treningi trafiają na dni oddalone od długiego biegu i od siebie, reszta to spokojne bieganie. Szybciej niż spokojnie biegniesz najwyżej ok. 20% kilometrów w bazie, 25% w budowie i 30% w szczycie przed półmaratonem i maratonem. Poniżej 15 km tygodniowo są tylko spokojne biegi z przebieżkami.",
                "Podsumowanie tygodnia (Postęp → Podsumowanie tygodnia) pokazuje, co zrobiłeś i pominąłeś, kilometraż w planie i wykonany, odstępstwa od planu według Garmina i zmianę prognozy na maraton. To prognoza z modelu planu, nie pomiar.",
                "Możesz biegać inaczej co drugi tydzień, np. 4 dni i 3 dni na zmianę. Długi bieg jest w każdym tygodniu. W tygodniu z mniejszą liczbą dni objętość jest trochę mniejsza (przy 3 zamiast 4 dniach ok. 80%), a mocnych treningów bywa mniej.",
                "Spokojne biegi mają czasem przebieżki albo krótkie podbiegi na końcu. W budowie i szczycie część długich biegów ma szybsze odcinki albo mocniejszy koniec, pozostałe są w całości spokojne.",
                "Trening możesz przenieść na inny dzień (jeśli tam coś jest, zamienią się miejscami) albo pominąć. Bieg z Garmina sam łączy się z treningiem z tego dnia.",
            ),
        ),
        GuideSection(
            "best-hour", "Najlepsza godzina na bieg", "Kiedy wyjść: pogoda, światło i Twój kalendarz.",
            listOf(
                "W powiadomieniu o treningu podpowiadam godzinę. Najpierw odrzucam pory zajęte w kalendarzu i burze, potem szukam godziny suchej i jasnej. W upał wybieram chłodniejsze godziny, najchętniej około zachodu słońca.",
                "• Zacznij od wpisania miejscowości: Ustawienia → Najlepsza godzina na bieg. GPS nie jest potrzebny.",
                "• Gdy zdecydowanie najlepiej biec wcześnie rano, piszę o tym poprzedniego wieczoru, o godzinie powiadomienia „Trening jutro”, nawet gdy jest ono wyłączone.",
                "• Kalendarz jest domyślnie wyłączony i wymaga zgody Androida. Czytam tylko godziny wydarzeń, nigdy tytuły.",
                "• Bez internetu używam ostatniej prognozy, jeśli ma mniej niż 14 godzin. Prognozy pochodzą z Open-Meteo.com (CC BY 4.0).",
            ),
        ),
        GuideSection(
            "garmin", "Garmin", "Biegi, forma i wysyłanie treningów na zegarek.",
            listOf(
                "Logujesz się raz. Hasła aplikacja nie zapisuje, tylko token logowania, zaszyfrowany na telefonie.",
                "• Nowe biegi pobierają się same po otwarciu aplikacji (najwyżej raz na godzinę), przed cotygodniową oceną planu, a w dni treningowe także w tle, mniej więcej co godzinę do 22:00, aż pojawi się bieg. Sprawdzanie w tle działa, gdy powiadomienie „Trening zaliczony” jest włączone. Możesz też użyć „Synchronizuj” w Ustawieniach.",
                "• Z Garmina pobieram biegi (dystans, czas, tętno), prognozy czasów zegarka, VO2max, rekordy życiowe i strefy tętna.",
                "• Z biegów z ostatnich tygodni kreator liczy Twój kilometraż, liczbę biegów, najdłuższy bieg i najlepsze czasy. Prognozy zegarka wchodzą same tylko wtedy, gdy w ostatnich 6 miesiącach nie było biegu na dystansie startu, bo bywają optymistyczne.",
                "• Rekordy życiowe z całej historii Garmina widać w kreatorze i w Postępie, ale do poziomu i temp nie wchodzą: liczy się tylko ostatnie pół roku.",
                "• Treningi wysyłasz na zegarek pojedynczo albo cały tydzień. Trafiają do kalendarza Garmin Connect z krokami i tempami. Gdy plan się zmieni, wysłane treningi aktualizują się same. W ustawieniach Garmina możesz włączyć automatyczne wysyłanie najbliższych dni.",
            ),
        ),
        GuideSection(
            "support", "Siła i mobilność", "Krótkie sesje obok biegania, dobrane do Twojego sprzętu.",
            listOf(
                "Dwie sesje w tygodniu, po około 20 minut: siła i mobilność. Trafiają na dni, w których nie przeszkadzają w akcentach i długim biegu. Możesz je wyłączyć w Ustawieniach.",
                "• Zaznacz, co masz w domu (gumy, hantle, kettlebell, stopień, wałek), a ćwiczenia dobiorą się do sprzętu. Bez sprzętu wszystko robisz z masą ciała.",
                "• Każde ćwiczenie ma animację, wskazówki i przycisk, który szuka filmu na YouTube. Animacje działają bez internetu.",
                "• Ćwiczenie, które Ci nie pasuje, wymienisz na inne z tej samej grupy. Zmienione i wykonane sesje zostają przy przeliczeniu planu.",
            ),
        ),
        GuideSection(
            "ai", "AI i Host serwer", "AI może czytać i zmieniać plan, gdy włączysz serwer.",
            listOf(
                "Host serwer działa tylko wtedy, gdy jego ekran jest otwarty, w Twojej sieci Wi-Fi, z tajnym tokenem. Daje AI (np. Claude na komputerze) dostęp przez MCP i API.",
                "• AI może zmieniać przyszłe treningi, starty i cele oraz przegenerować plan.",
                "• AI zmienia też ustawienia treningu: dni biegowe, poziom, aktualny wynik (tempa) i urlopy. Plan przelicza się wtedy od dziś.",
                "• AI porównuje wykonany trening z biegiem z Garmina (dystans, tempa, odcinki), widzi pominięte treningi i może je przesunąć na wolny dzień albo pominąć.",
                "• AI czyta tygodniowe podsumowanie: co zrobione i pominięte, kilometraż w planie i wykonany oraz zmianę prognozy na maraton.",
                "• Ręcznie zmienione treningi (zamienniki, edycje) zostają przy przeliczeniu planu; aplikacja i AI pytają, zanim je nadpiszą.",
                "• Wykonane biegi, historia i połączenie z Garminem są tylko do odczytu.",
                "Każda zmiana AI trafia do historii zmian (Ustawienia, Historia zmian), tak samo jak Twoje przeliczenia i przesunięcia. Możesz cofnąć dowolny wpis: cofa on też wszystkie późniejsze zmiany.",
            ),
        ),
        GuideSection(
            "data", "Twoje dane", "Wszystko zostaje na telefonie.",
            listOf(
                "Plan, biegi, starty i ustawienia są tylko na telefonie. Aplikacja nie ma konta i niczego nie wysyła poza Garmina (i AI, gdy sam włączysz Host serwer).",
                "Kopia zapasowa na Dysk Google jest w planach.",
            ),
        ),
    )
}
