# Jottix pro Milana — Apple (iPadOS & iOS) verze

Nativní aplikace pro **iPad a iPhone (iPadOS 17+ / iOS 17+)** napsaná ve **Swift + SwiftUI + Metal**, s plnou podporou **Apple Pencil** (přítlak, náklon, azimut, Apple Pencil Hover kurzor, dvojité klepnutí na tužku pro přepnutí Štětec/Guma a palm rejection).

---

## Jak nainstalovat na Milanův iPad přímo z Windows (bez Macu)

Součástí repozitáře je připravený **GitHub Actions workflow** ([`.github/workflows/build-ios-ipa.yml`](../.github/workflows/build-ios-ipa.yml)), který na bezplatném macOS serveru GitHubu automaticky spustí testy a sestaví instalační soubor **`JottixProMilana.ipa`**.

### 1. Nahrání projektu na GitHub
Vytvoř si na [GitHubu](https://github.com/new) nový repozitář (klidně **Private**, GitHub Actions fungují i pro soukromé repozitáře) a ve složce `Paint` spusť v terminálu:

```powershell
git init
git add .
git commit -m "Jottix pro Milana - iOS/iPadOS"
git branch -M main
git remote add origin https://github.com/<TVUJ-UCET>/<NAZEV-REPO>.git
git push -u origin main
```

### 2. Stažení hotového souboru `JottixProMilana.ipa`
1. Na GitHubu otevři záložku **Actions** → vyber workflow **Build Jottix pro Milana (.ipa)**.
2. Build se spustí automaticky po nahrání (nebo klikni na **Run workflow**).
3. Po dokončení (cca 3–5 minut) sjeď dolů do sekce **Artifacts** a stáhni **`JottixProMilana-ipa`** (rozbalíš ZIP a uvnitř je `JottixProMilana.ipa`).

### 3. Odeslání na Milanův iPad z Windows (přes Sideloadly nebo AltStore)
1. Nainstaluj na Windows zdarma program **[Sideloadly](https://sideloadly.io/)** (nebo AltStore) a ujisti se, že máš nainstalovaný **iTunes / Apple Devices** z webu Apple (kvůli USB ovladači).
2. Připoj Milanův iPad kabelem k PC a na iPadu potvrď **Důvěřovat tomuto počítači**.
3. Otevři **Sideloadly**:
   - Přetáhni do něj stažený soubor **`JottixProMilana.ipa`**.
   - Do pole **Apple ID** zadej běžný Apple účet (klidně Milanův).
   - Klikni na **Start** a potvrď heslo / dvoufaktorový kód Apple ID.
4. Na Milanově iPadu po instalaci jdi do:
   - **Nastavení → Obecné → VPN a správa zařízení** → klepni na svůj Apple ID profil → **Důvěřovat**.
   - *(Pokud je iOS 16+, může být nutné zapnout i **Nastavení → Soukromí a zabezpečení → Vývojářský režim**.)*
5. **Obnova po 7 dnech (zdarma Apple ID)**:
   - U bezplatného Apple účtu vyprší podpis po 7 dnech (data a kresby v aplikaci zůstanou zachována).
   - V **Sideloadly** stačí zaškrtnout **Wi-Fi Refresh** (automatická obnova přes domácí Wi-Fi, když je zapnutý počítač) nebo iPad po 7 dnech znovu na chvilku připojit / použít AltStore. *(S placeným Apple Developer účtem za $99/rok platí podpis celý rok a dá se poslat i přes TestFlight.)*

---

## Co aplikace obsahuje

- **Metal GPU kreslicí engine (`JottixShaders.metal`, `JottixMetalRenderer.swift`)**:
  - 14 přednastavených štětců (Tužka HB/6B, Technické pero, Studio Ink, Kaligrafické pero, Akryl, Olej, Airbrush, Gumy, Rozmazání/Smudge) + vlastní Brush Studio (průtok, tvrdost, rozestup, StreamLine stabilizátor, křivky přítlaku, rozptyl, zúžení, zrno).
  - Neomezené vrstvy a skupiny, **16 režimů prolnutí** (Normal, Multiply, Screen, Overlay, Soft Light, Hard Light, Add, Color Dodge, Color Burn, Darken, Lighten, Difference, Hue, Saturation, Color, Luminosity), Alpha Lock, Ořezové masky, Masky vrstev a Referenční vrstva.
  - **ColorDrop** (přetažení barvy ze vzorku na plátno s plynulou tolerancí při podržení).
  - **Pomocné linky a symetrie** (2D mřížka, Svislá, Vodorovná, Kvadrant, Radiální/Kaleidoskop, 1-bodová a 2-bodová perspektiva + Asistované kreslení).
  - **QuickShape** (podržením na konci tahu automaticky zarovná přímku, kruh, elipsu, trojúhelník nebo obdélník).
  - **Výběr** (Laso, Obdélník, Elipsa, Kouzelná hůlka, Invertovat, Vyplnit), **Transformace** (Poměrně, Volně, Deformace 4 rohů), **Filtry** (HSB, Rozostření/Ostrost, Tónové křivky, Zkapalnění/Liquify), **Textová vrstva**, **Referenční okno**, **QuickMenu** (tažení 3 prsty dolů) a **Zen režim** (klepnutí 4 prsty).
  - **Import & Export Adobe Photoshop `.psd`** (všechny vrstvy, režimy prolnutí, průhlednost, RLE PackBits komprese).
  - **Časosběrné video (Timelapse)** automaticky nahrávané v pozadí s exportem do **MP4 (H.264)** přímo do aplikace Fotky.
- **Lokalizace**: Kompletní čeština (`cs.lproj`) a angličtina (`en.lproj`), personalizováno jako **Jottix pro Milana**.

---

## Sestavení na Macu (Xcode)

1. Otevři projekt přímo v Xcode 15+:
   ```bash
   open apple/JottixProMilana.xcodeproj
   ```
   *(Volitelně můžeš projekt kdykoli přegenerovat přes `xcodegen generate` ze souboru `apple/project.yml`.)*
2. V Xcode vyber cíl **JottixProMilana**, v záložce **Signing & Capabilities** nastav svůj **Team** a stiskni **Cmd + R** pro instalaci na iPad/iPhone (nebo **Cmd + U** pro spuštění testů `JottixDomainTests`).
