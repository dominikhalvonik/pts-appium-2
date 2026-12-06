# TestLab Shop · Cvičenie 09

## Appium Android II a backend

Kompletný Java/Maven projekt k prezentácii **09_Appium_Android_II_a_backend.pptx**. Nadväzuje na fungujúci Android emulátor, Appium a debug APK z cvičenia 08. Prepája prípravu dát cez REST Assured s kontrolou tej istej objednávky v natívnej Android aplikácii.

Každý integračný test si vytvorí vlastný pracovný priestor `run-*`, účet a potrebné dáta. Referenčnú objednávku identifikuje konkrétnym UUID. Po teste sa jeho pracovný priestor odstraňuje, aby ďalší beh začínal nezávisle.

## Čo projekt overuje

| Test | Vrstva | Hlavné overenie |
|---|---|---|
| `MobileOrderFromApiTest` | REST Assured + Appium | API vytvorí objednávku; mobil zobrazí práve jej UUID, stav `created`, sumu 8563 centov a položky KB-001 × 2, MS-001 × 1 |
| `MobileBackendUnavailableTest` | Lokálny HTTP proxy + Appium | História objednávok zobrazí chybu `SIMULATED_OUTAGE` pri riadenej odpovedi HTTP 503; po obnovení odpovedí a obnovení obrazovky znovu načíta dáta |
| `OrderIdempotencyApiTest` | REST Assured | Rovnaký `Idempotency-Key` a telo vrátia pôvodnú objednávku bez ďalšieho odpočtu skladu; zmenené telo s rovnakým kľúčom sa odmietne |

Scenár výpadku simuluje **jednu konkrétnu chybu HTTP pri načítaní histórie**. Proxy blokuje iba `GET` s `route=/orders`; health, autentifikáciu, detail `/orders/{uuid}` a ostatné operácie preposiela do skutočného PHP backendu. Nejde o vypnutie Wi-Fi, odpojenie emulátora ani zastavenie MariaDB.

## Predpoklady

- JDK **21** pre Maven aj IntelliJ. Java 17 zostáva jazykovým cieľom samostatnej Android aplikácie.
- Fungujúci TestLab Shop 1.0.0 s PHP a MariaDB.
- Debug APK pôvodnej aplikácie `sk.testlab.shop` z cvičenia 08.
- Pri mobilných testoch spustený emulátor a Appium s UiAutomator2.
- Povolené testovacie API backendu a jeho tajný kľúč na počítači, ktorý spúšťa testy.

Tento ZIP obsahuje testovací projekt. **Android zdrojový projekt ani APK nie sú priložené.** Použite svoju fungujúcu aplikáciu z cvičenia 08; pre túto úlohu ju netreba meniť.

Ak už Appium funguje, ponechajte svoje kompatibilné nastavenie. Pri novej inštalácii nadväzuje balík na Appium **3.9.1**, UiAutomator2 **8.7.3** a Node.js **24.22.3 LTS** z cvičenia 08. Maven používa Appium Java Client **10.1.1**, Selenium **4.49.0**, JUnit Jupiter **5.12.2** / Platform **1.12.2** a REST Assured **5.5.7**. Konkrétne Java závislosti sú pripnuté v `pom.xml`.

## 1. Povoľte prípravu izolovaných dát v backende

Tento krok sa vykonáva **v pôvodnom PHP projekte**, nie v Maven projekte. Predvolený backend má testovacie API vypnuté. Na automatické vytváranie a odstraňovanie fixtures potrebuje súčasne tieto nastavenia:

```dotenv
APP_ENV=testing
ENABLE_TEST_API=true
TEST_API_KEY=SEM_VLOZTE_NOVY_NAHODNY_KLUC
```

Vygenerujte si vlastný kľúč. Na počítači s PHP:

```powershell
php -r "echo bin2hex(random_bytes(32)), PHP_EOL;"
```

Ak máte PHP iba v už bežiacom Docker kontajneri, spustite z priečinka s pôvodným `compose.yaml`:

```powershell
docker compose exec app php -r "echo bin2hex(random_bytes(32)), PHP_EOL;"
```

Výsledok je 64 hexadecimálnych znakov. Rovnaký výsledok použite na serveri aj ako `api.test.key` v lokálnej konfigurácii testov. Zástupný text z príkladu nie je platnou náhradou náhodného kľúča.

### Backend cez Docker Compose

Upravte existujúci súbor `.env` v pôvodnom PHP projekte. Zmeňte iba príslušné nastavenia; zachovajte databázové heslá a ostatnú funkčnú konfiguráciu. Pre základné cvičenie používajte `FAULT_MODE=none`.

Po zmene `.env` obnovte proces aplikácie, aby dostal nové environment premenné:

```powershell
docker compose up -d --force-recreate app
```

Tento postup nevyžaduje odstránenie databázy ani volume. **Nepoužívajte `docker compose down -v` ako postup na zapnutie testovacieho API.**

### Backend bez Docker Compose

Pôvodné PHP automaticky nečíta súbor `.env`. Doplňte do existujúceho poľa nastavení v súkromnom `app/config.local.php`:

```php
'app_env' => 'testing',
'enable_test_api' => true,
'test_api_key' => 'SEM_VLOZTE_NOVY_NAHODNY_KLUC',
'fault_mode' => 'none',
```

Zachovajte existujúce nastavenia pripojenia k MariaDB. Alternatívou sú skutočné environment premenné PHP procesu; tie majú podľa pôvodného `app/bootstrap.php` prednosť pred lokálnym PHP configom.

**Používajte výučbovú inštanciu s fiktívnymi dátami.** Testovací kľúč umožňuje spravovať všetky `run-*` priestory tejto inštancie, preto patrí iba do dôveryhodného testovacieho procesu. Pri samostatnej práci študentov používajte oddelené inštancie alebo riadené spúšťanie vyučujúcim. Kľúč sa nevkladá do Android aplikácie, APK ani do zdieľaného repozitára; mobil dostane iba bežný vygenerovaný účet.

## 2. Rozbaľte projekt a doplňte APK

Rozbaľte ZIP napríklad do `C:\projekty\TestLabShop-Appium-Backend-Cvicenie09`. V tomto priečinku je `pom.xml`.

Ak máte APK uložené podľa návodu z cvičenia 08, skopírujte ho takto:

```powershell
Set-Location C:\projekty\TestLabShop-Appium-Backend-Cvicenie09
New-Item -ItemType Directory -Force .\apps | Out-Null
Copy-Item 'C:\projekty\TestLabShop-Appium-Cvicenie08\apps\testlab-shop-debug.apk' '.\apps\testlab-shop-debug.apk'
```

Zdrojovú cestu upravte podľa svojej inštalácie. `app.path` môže smerovať aj priamo na už existujúce zostavené APK. V súboroch `.properties` používajte vo Windows lomky `/`, napríklad `C:/projekty/TestLabShopAndroid/app/build/outputs/apk/debug/app-debug.apk`.

## 3. Lokálna konfigurácia

Predvolené hodnoty sú v `config/test.properties`. Svoj tajný kľúč a odlišné adresy zapíšte do **`config/test.local.properties`**, ktorý Git ignoruje. Ak súbor ešte nemáte, môžete si pripraviť kópiu lokálnej šablóny:

```powershell
Copy-Item .\config\test.local.properties.example .\config\test.local.properties
```

Skontrolujte tieto hodnoty:

```properties
appium.url=http://127.0.0.1:4723/
device.udid=emulator-5554
app.path=apps/testlab-shop-debug.apk
app.base.url=http://10.0.2.2:8080/
api.base.url=http://127.0.0.1:8080/
api.test.key=SEM_VLOZTE_ROVNAKY_NAHODNY_KLUC_AKO_NA_SERVERI
timeout.seconds=30
http.timeout.seconds=15
proxy.bind.address=127.0.0.1
proxy.port=18080
proxy.device.base.url=http://10.0.2.2:18080/
```

Konfiguračné súbory ukladajte ako **UTF-8**. Dodaná konfigurácia používa ASCII obsah; diakritiku v prípadných vlastných hodnotách možno zapísať aj štandardnými Java properties escape sekvenciami `\uXXXX`. Nepreberajte starý súbor v kódovaní Windows-1250 bez konverzie.

Prihlasovací e-mail a heslo z cvičenia 08 tu nenastavujete. Test si vytvorí vlastný účet cez fixtures a prihlási sa ním cez API aj mobil.

### Význam adries

| Nastavenie | Kto ho používa | Predvolený význam |
|---|---|---|
| `appium.url` | Java klient na PC | Riadiaci Appium server na porte 4723 |
| `api.base.url` | REST Assured a proxy na PC | Skutočný PHP backend z pohľadu počítača |
| `app.base.url` | Android aplikácia | Ten istý backend z pohľadu emulátora |
| `proxy.bind.address` a `proxy.port` | Lokálny Java proces | Rozhranie a port, na ktorých proxy počúva |
| `proxy.device.base.url` | Android počas testu výpadku | Proxy dostupný z emulátora |

`api.base.url` a `app.base.url` môžu mať odlišnú IP adresu, ale musia smerovať na **tú istú inštaláciu a databázu TestLab Shop**. Do koreňa backendu nevkladajte `api/index.php`, `?route=...` ani `#/orders`. API klient si routovanie doplní sám.

Predvolený postup používa štandardný Android emulátor, kde `10.0.2.2` označuje hostiteľský počítač. Proxy na `127.0.0.1:18080` je z neho dostupný cez `10.0.2.2:18080`. Fyzické zariadenie potrebuje osobitne dostupnú LAN adresu, explicitné lokálne LAN rozhranie v `proxy.bind.address` a zodpovedajúce nastavenie firewallu; základné cvičenie je pripravené pre emulátor.

## 4. Spustite prostredie a testy

PHP a MariaDB ponechajte spustené. Pre mobilné testy spustite emulátor, skontrolujte jeho UDID a otvorte samostatný terminál Appium:

```powershell
adb devices -l
appium.cmd --address 127.0.0.1 --port 4723 --log-level info
```

Pred testom ukončite aktívnu reláciu Appium Inspectora. Emulátor má v danom okamihu ovládať iba jeden testovací proces.

Z koreňa Maven projektu v druhom PowerShelli:

```powershell
# Mobilne scenare: objednavka z API a obnova historie po HTTP 503.
.\mvnw.cmd test

# Idempotencia API; nepotrebuje Appium, emulator ani APK.
.\mvnw.cmd -Papi-only test

# Mobilne aj API scenare spolu.
.\mvnw.cmd -Pall-tests test

# Pomocne kontroly bez mobilu a bez ziveho backendu.
.\mvnw.cmd -Poffline-checks test
```

Maven Wrapper používa pripnutý Maven 3.9.9. **Systémový Maven ani `mvn` na PATH nie sú potrebné.** Prvé stiahnutie Maven a závislostí potrebuje internet. V profile `api-only` stále potrebujete skutočný backend a testovací API kľúč. Profil `offline-checks` nenahrádza živé akceptačné overenie.

Skripty `run-tests.cmd`, `run-api-tests.cmd` a `run-checks.cmd` spúšťajú zodpovedajúce Maven príkazy z koreňa projektu. `start-appium.cmd` spúšťa Appium a `check-environment.cmd` vypíše verzie a dostupnosť nástrojov; samotný výpis nástrojov ešte nepotvrdzuje úspešnú mobilnú session.

### IntelliJ IDEA

Otvorte tento `pom.xml` ako Maven projekt. Nastavte **Project SDK, Maven Importer a Maven Runner JRE na JDK 21**, obnovte Maven závislosti a skontrolujte pracovný priečinok projektu. Samostatnú mobilnú triedu môžete spustiť zelenou šípkou; Maven profily vyberajte v okne Maven alebo termináli.

Pri probléme s pôvodným nastavením Java 8 skontrolujte aj language level a Java Compiler target bytecode. Nemiešajte starý `pom.xml` alebo run konfiguráciu z iného cvičenia s týmto projektom.

## Referenčná objednávka

API pripraví nasledujúce dáta v novom pracovnom priestore:

| Údaj | Očakávanie |
|---|---:|
| KB-001 | 2 kusy po 3490 centov |
| MS-001 | 1 kus po 1990 centov |
| Medzisúčet | 8970 centov |
| Kupón STUDENT10 | Zľava 897 centov |
| Kuriér | 490 centov |
| Celkom | **8563 centov / 85,63 €** |
| Stav | `created` |

UUID sa preberá z odpovede na vytvorenie konkrétnej objednávky. Test nehľadá „najnovšiu objednávku“ zo spoločnej histórie. Očakávané cenové pravidlo má vlastnú známu hodnotu 8563 centov; rovnosť dvoch rovnako chybných výstupov by sama nestačila.

Pri idempotentnom opakovaní sa používa rovnaký kľúč aj rovnaké telo požiadavky. Prvé vytvorenie má HTTP 201, opakovanie HTTP 200 s tým istým UUID. Počet objednávok ani sklad sa druhýkrát nezmení. Zmenené telo s pôvodným kľúčom sa odmietne ako HTTP 409 `IDEMPOTENCY_CONFLICT`.

## Životný cyklus dát a mobilnej session

Nový beh si vytvára vlastný `run-*` priestor. Pri bežnom dokončení aj pri zachytenom zlyhaní sa test pokúsi uvoľniť session a odstrániť **iba svoj** priestor. Referenčná objednávka preto po úspešnom cleanup nezostáva v histórii na ručné prezeranie.

Reset Android aplikácie obnovuje lokálny stav zariadenia. Vytvorenie alebo odstránenie serverovej fixture je samostatná operácia API. Reset lokálnych dát nevracia sklad a sám neodvoláva existujúce serverové tokeny.

Pri proxy scenári sa počas riadneho upratania po odhlásení obnoví aj priama adresa backendu v mobilnej aplikácii. Až potom sa ukončí driver a lokálny proxy.

Ak proces násilne zastavíte, vypadne backend alebo sa stratí odpoveď počas vytvárania fixture, upratanie nemusí prebehnúť. Vyučujúci odstráni iba identifikovaný osirelý priestor, ktorý patrí tomuto behu. Postup je v [Riešení problémov](docs/RIESENIE_PROBLEMOV.md); nerobí sa plošný reset demo dát.

## Výsledky a dokumentácia

JUnit výstupy sú v `target/surefire-reports/`. Mobilný beh vytvára vlastný priečinok `target/artifacts/run-<UTC-čas>-<uuid>/`. Podľa výsledku môže obsahovať `run.json`, snímku objednávky `api-order.json`, screenshot úspechu alebo zlyhania, `diagnostics.txt`, `page-source.xml` a informácie o zlyhaní upratania v `cleanup.txt`. Diagnostika závislá od mobilnej session nemôže vzniknúť, ak sa session nevytvorila.

Pred použitím `clean` si dôležité výstupy uložte mimo `target`. Pôvodný API kľúč ani vygenerované heslá nepatria do odovzdávaných materiálov.

| Súbor | Obsah |
|---|---|
| [docs/PRIEBEH_CVICENIA.md](docs/PRIEBEH_CVICENIA.md) | Plán hodiny a kontrolné body |
| [exercises/ZADANIE_PRE_STUDENTA.md](exercises/ZADANIE_PRE_STUDENTA.md) | Samostatná úloha a voliteľné rozšírenia |
| [docs/RIESENIE_PRE_VYUCUJUCEHO.md](docs/RIESENIE_PRE_VYUCUJUCEHO.md) | Očakávania, interpretácia výsledkov a hodnotenie |
| [docs/RIESENIE_PROBLEMOV.md](docs/RIESENIE_PROBLEMOV.md) | Konfigurácia, Java, fixtures, proxy, Appium a cleanup |
| [docs/OVERENIE.md](docs/OVERENIE.md) | Skutočný rozsah overenia dodaného balíka |
| [docs/ZDROJE.md](docs/ZDROJE.md) | Použité kontrakty a primárne zdroje |

Presné resource IDs a správanie Android klienta vychádzajú z pôvodnej aplikácie. Názvy a ceny v riadku objednávky nemajú všetky samostatné ID; prístup k nim je zapuzdrený v Page Objecte a viaže sa na štruktúru karty. Jednou z voliteľných úloh je doplniť týmto hodnotám stabilné ID v Android aplikácii.
