# EcoBaterie

O aplicație Android simplă pentru economisirea bateriei. Interfața e în română.

## Ce face

**Baterie**
- Arată nivelul, starea încărcării, temperatura, tensiunea și sănătatea bateriei.
- Desenează un grafic pentru ultimele 24 de ore și calculează consumul mediu (% pe oră) și autonomia estimată.
- Trimite o alertă când bateria ajunge la limita aleasă (60–100%, implicit 80%), ca să scoți încărcătorul la timp.

**Moduri** (separate de cele Samsung)
- **Normal** îți pune înapoi exact setările pe care le aveai înainte.
- **Economic** setează luminozitatea la 40% și stingerea ecranului la 30 s. Oprește rotirea automată și, cu permisiunea avansată, pornește economisirea de sistem, reduce animațiile, trece ecranul la 60 Hz și oprește Always On Display.
- **Ultra** setează luminozitatea la 15% și stingerea ecranului la 15 s. Oprește vibrațiile și sunetele la atingere și, cu permisiunea avansată, face ecranul alb-negru și oprește animațiile. În plus, folosește un ecran de start negru, doar cu până la 6 aplicații alese.
- **Ultra automat la 40 °C** pornește Ultra când bateria ajunge la 40 °C și revine la modul de dinainte sub 37 °C. Are buton separat de pornire și oprire.
- Permisiunea avansată e opțională și se dă o singură dată, de pe calculator: `adb shell pm grant md.ecobaterie android.permission.WRITE_SECURE_SETTINGS`

**Control automat** (prin Shizuku, fără calculator)
- Pune aplicațiile alese pe „Restricted” la baterie.
- Le oprește forțat după ce ieși din ele (imediat, după 1 min sau după 5 min) și la stingerea ecranului.
- Tot prin Shizuku poate acorda și permisiunea avansată pentru moduri, fără calculator.

**Control automat** (prin Shizuku, fără root și fără calculator)
- Pune aplicațiile alese pe „Restricted”, ca să nu mai consume baterie în fundal.
- Le oprește forțat după ce ieși din ele (imediat, după 1 min sau după 5 min) și imediat ce se stinge ecranul.
- Tot prin Shizuku acordă permisiunea avansată pentru moduri, fără calculator.

**Aplicații**
- Arată ce aplicații au stat cel mai mult pe ecran în ultimele 24 de ore.
- Atingi o aplicație și ajungi direct la pagina ei din Setări, unde o poți opri forțat sau îi poți restricționa bateria.

**Economisire**
- Butonul „Mod economic” pune luminozitatea la 25% și stingerea ecranului la 30 de secunde, dintr-o atingere.
- Ai control pentru luminozitate și pentru timpul de stingere a ecranului.
- Ai scurtături spre economisirea bateriei, Wi-Fi, date mobile, Bluetooth, locație, afișaj și optimizarea aplicațiilor.
- Găsești câteva sfaturi practice.

Aplicația e făcută să consume ea însăși foarte puțin: nu are niciun serviciu care să ruleze permanent. Verificările se fac cu WorkManager (la ~15 minute, iar mai des doar când telefonul e la încărcat și se apropie de limită).

**Cerințe:** Android 8.0 sau mai nou.

---

## Cum obții APK-ul

### Varianta A: de pe telefon, cu GitHub (gratuit)

1. Fă-ți cont pe github.com, din browser, și creează un repository nou cu **New repository**. Poate fi privat.
2. În repository, alege **Add file → Upload files**, încarcă arhiva `EcoBaterie.zip` așa cum e (nedezarhivată) și apasă **Commit changes**.
3. Alege **Add file → Create new file**. La nume scrie exact `.github/workflows/build.yml`, lipește textul de mai jos și apasă **Commit changes**:

```yaml
name: Construieste APK
on: [push, workflow_dispatch]
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - run: unzip -o EcoBaterie.zip -d src
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: 17
      - uses: gradle/actions/setup-gradle@v4
      - run: cd src/EcoBaterie && chmod +x gradlew && ./gradlew assembleDebug
      - uses: actions/upload-artifact@v4
        with:
          name: EcoBaterie-apk
          path: src/EcoBaterie/app/build/outputs/apk/debug/*.apk
```

4. Deschide tab-ul **Actions**. Build-ul pornește singur și durează 3–6 minute.
5. Când apare bifa verde, deschide build-ul și descarcă **EcoBaterie-apk** de la *Artifacts*.
6. Dezarhivează-l și instalează `app-debug.apk`. Telefonul îți va cere să permiți instalarea din această sursă.

### Varianta A2: de pe calculator, cu GitHub

Urcă tot conținutul folderului `EcoBaterie`, cu tot cu folderul `.github`, într-un repository nou. Workflow-ul inclus pornește singur; APK-ul îl găsești în **Actions → Artifacts**.

### Varianta B: în Android Studio (pe calculator)

1. Instalează Android Studio de pe developer.android.com/studio.
2. **File → Open** și alege folderul `EcoBaterie`. Așteaptă să se termine sincronizarea Gradle.
3. **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
4. APK-ul apare în `app/build/outputs/apk/debug/app-debug.apk`.

Ca s-o rulezi direct pe telefon: activează „Opțiuni dezvoltator → Depanare USB”, conectează telefonul prin cablu și apasă ▶ Run.

---

## Permisiuni (toate opționale, cerute doar când folosești funcția)

| Permisiune | Pentru ce | Cum se acordă |
|---|---|---|
| Notificări | Alerta „bateria a ajuns la 80%” | Fereastră de confirmare (Android 13+) |
| Acces la utilizare | Lista de aplicații | Manual, din Setări (aplicația te duce acolo) |
| Modificarea setărilor de sistem | Luminozitate și stingerea ecranului | Manual, din Setări (aplicația te duce acolo) |

## Limitele impuse de Android (valabile pentru orice aplicație din Magazin Play)

- Aplicațiile obișnuite nu pot opri alte aplicații. „Task killer”-ele nu funcționează pe Android modern și oricum cresc consumul.
- Wi-Fi-ul, datele mobile și modul de economisire nu pot fi pornite sau oprite direct. Aplicația deschide panoul de sistem potrivit.
- Consumul exact în mAh pe fiecare aplicație îl vede doar sistemul. Aici se folosește timpul pe ecran, care e cel mai bun indicator disponibil.

## Structura codului

```
app/src/main/java/md/ecobaterie/
├── MainActivity.kt     – pornire, navigare între cele 3 ecrane
├── Battery.kt          – citirea stării bateriei
├── History.kt          – istoric 7 zile + calcul consum mediu
├── Work.kt             – sarcini în fundal (WorkManager) + alerta de încărcare
├── AppUsage.kt         – timpul pe ecran al aplicațiilor
├── SystemSettings.kt   – luminozitate, stingere ecran, scurtături
├── BatteryScreen.kt    – ecranul „Baterie”
├── AppsScreen.kt       – ecranul „Aplicații”
├── SaveScreen.kt       – ecranul „Economisire”
├── Theme.kt, Format.kt, Prefs.kt
```

Tehnologii: Kotlin, Jetpack Compose (Material 3), WorkManager.
