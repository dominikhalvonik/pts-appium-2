# APK z cvičenia 8

Sem skopírujte funkčné **debug APK pôvodnej natívnej aplikácie TestLab Shop** ako `testlab-shop-debug.apk`. Alternatívou je absolútna cesta `app.path` v `config/test.local.properties`.

Používa sa rovnaká aplikácia s balíkom `sk.testlab.shop` a aktivitou `sk.testlab.shop.ui.MainActivity`. Zdroj aplikácie ani zostavené APK tento testovací ZIP neduplikuje. APK už máte z cvičenia 8; netreba ho meniť ani znovu zostavovať. Debug variant povoľuje lokálne HTTP adresy backendu a testovacieho proxy.

Testy vytvárajú novú Android reláciu s `noReset=false` a `fullReset=false`. Lokálne údaje aplikácie sa resetujú. Serverové dáta sa spravujú samostatne cez izolované API fixtures.
