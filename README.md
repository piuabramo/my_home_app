# my_home_app

App Android per controllare casa: tensione di rete, produzione fotovoltaica e apertura del cancello, con widget per la home e Android Auto.

I dati arrivano da **[my_home_server](../my_home_server)**, che gira sull'Orange Pi. Il riferimento completo delle API, con autenticazione, formati ed errori, è in `my_home_server/API.md`.

```
 Telefono (app, widget, Android Auto)
        │  HTTPS + token Bearer "mhs_…"
        ▼
 https://home.abramo.cloud  (Cloudflare Tunnel)
        ▼
 Orange Pi — my_home_server :9000
        ├─ Shelly PM Mini  → tensione, frequenza, potenza (1 lettura/s)
        ├─ Fronius Primo   → produzione FV, stato inverter (5 s di giorno)
        └─ relè cancello   → impulso di apertura (relè Shelly; simulato se il server è in modalità simulation)
```

## Primo avvio

1. Sull'Orange Pi crea un token per il telefono, che viene mostrato una sola volta:
   ```sh
   cd my_home_server && .venv/bin/python auth.py token add telefono-NOME --user NOME
   ```
2. Nell'app lascia l'indirizzo `https://home.abramo.cloud` e incolla il token. Se il tunnel non è attivo, dalla rete di casa usa `http://192.168.178.87:9000`. L'app lo verifica con `GET /api/me` prima di salvarlo.

Per revocare un telefono si usa `auth.py token del telefono-NOME`. Alla richiesta successiva l'app riceve un 401: torna alla schermata del token e smette di interrogare il server. Lo stesso fanno widget e auto.

Il token è cifrato con una chiave dell'Android Keystore e non finisce nei backup. Viene inviato solo all'indirizzo configurato.

## Cosa mostra

L'app chiede `GET /api/summary`: ogni 5 s quando è in primo piano, ogni 10 s in auto, ogni 15 min per i widget. Applica le regole di `API.md`:

| Valore | Avviso mostrato quando |
|---|---|
| Tensione di rete (V) | fuori dalla fascia 207–253 V, oppure lettura più vecchia di 15 s ("Lo Shelly non risponde") |
| Frequenza (Hz), potenza linea Shelly (W) | lettura vecchia, come sopra |
| Produzione attuale (kW), stato inverter | `err` ≠ 0 ("Errore inverter, codice N"); lettura più vecchia di 2 min, salvo di notte con stato -1 |
| Prodotta oggi (kWh) | sezione del server in errore |

Se il server o il tunnel non rispondono (timeout, pagine HTML 5xx di Cloudflare), l'app mostra "Server di casa non raggiungibile". Poi riprova a intervalli crescenti, fino a uno ogni 60 s.

## Installare sul telefono

L'APK firmato è in `dist/Casa-<versione>.apk` (non versionato).

- **Dal PC**: con il debug USB attivo, `adb install -r dist/Casa-0.2.0.apk`.
- **Senza PC**: copia l'APK sul telefono, aprilo dal gestore file e consenti *Installa app sconosciute* per quell'app quando richiesto.

Gli aggiornamenti si installano sopra la versione precedente solo se firmati con la **stessa chiave**.

## Compilare

Apri la cartella `android/` con Android Studio, oppure compila da terminale:

```sh
cd android
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease      # app/build/outputs/apk/release/app-release.apk (firmato)
./gradlew testDebugUnitTest    # test del client API e delle regole di sopra
```

La release si firma con la chiave indicata in `android/keystore.properties`, non versionato:

```properties
storeFile=C:/percorso/my_home_app-release.jks
storePassword=…
keyAlias=my_home_app
keyPassword=…
```

Senza quel file `assembleRelease` produce un APK non firmato, che non si può installare. **Conserva un backup di chiave e password**: se le perdi, per aggiornare l'app dovrai disinstallarla e reinstallarla.

- La build **release** accetta HTTPS, e HTTP solo verso `192.168.178.87` (l'Orange Pi in rete locale).
- La build **debug** accetta HTTP verso qualsiasi indirizzo, per i test.

## Widget

Tieni premuto sulla home, scegli *Widget* e cerca **Casa**.

- **Casa · valori**: tutti i valori sopra, con l'ora dell'ultimo aggiornamento e il pulsante ↻. Se è stretto i nomi vengono troncati: allargalo a 3 colonne.
- **Casa · comandi**: il pulsante del cancello. Chiede sempre conferma prima di inviare.
- **Casa · tensione**: la tensione attuale in grande, con la frequenza. Diventa rossa se è fuori norma o lo Shelly non risponde.
- **Casa · fotovoltaico**: la produzione attuale in grande, con il totale di oggi e lo stato dell'inverter.

I widget si aggiornano ogni 15 minuti circa (limite di Android) e quando apri l'app. Per un valore aggiornato tocca ↻.

## Android Auto

In auto c'è solo il pulsante **Apri cancello**, un riquadro grande con la foto del cancello (`res/drawable-nodpi/photo_gate.jpg`). Il pulsante apre una schermata di conferma. Tensione e fotovoltaico restano nell'app e nei widget. Ogni comando che l'app riceve dal server diventa un pulsante; oggi il pulsante del cancello lo costruisce l'app a partire dalla sezione `gate` del server.

L'app contiene due interfacce per l'auto:

- **IoT** (`car/HomeScreen.kt`, Car App Library): griglia di riquadri, schermata di conferma con la foto.
- **Multimediale** (`car/media/HomeMediaService.kt`): Android Auto la mostra come un'app audio. Toccando *Apri cancello* si apre la schermata "in riproduzione" con la foto e il pulsante ✓ **Conferma**: solo quello, entro 30 s, invia il comando. Ogni tocco porta a uno stato esplicito (in riproduzione, in corso, esito o errore): senza, Android Auto mostra "Impossibile caricare la selezione".

Perché due: Android Auto scarta le app della Car App Library installate fuori dal Play Store (log `CAR.VALIDATOR: Package DENIED`). L'opzione *Origini sconosciute* vale solo per le app multimediali. Da quando l'app dichiara anche la parte multimediale (`<uses name="media" />`), Android Auto la accetta. Nel simulatore (DHU) usa l'interfaccia IoT, **nell'auto vera la versione multimediale**: va provata quella. Per vederla nel DHU serve una build di prova con `android:enabled="false"` su `HomeCarAppService` (il telefono non permette di disattivarlo via `adb`).

Protezioni della versione multimediale:

- Il cancello si apre solo con il pulsante Conferma, dopo aver toccato la sua voce.
- Play automatico, tasti al volante e comandi vocali vengono ignorati.
- Collegamenti e comandi sono accettati solo da Android Auto vero, verificato da pacchetto e firma. La versione IoT applica lo stesso controllo.

Per usarla con un APK installato a mano:

1. Sul telefono apri *Impostazioni → App → Android Auto*, poi *Altre impostazioni nell'app*.
2. Tocca più volte *Versione* finché si attivano le **impostazioni sviluppatore**.
3. Dal menu ⋮ apri *Impostazioni sviluppatore* e attiva **Origini sconosciute**.
4. In *Personalizza Avvio app* controlla che Casa sia spuntata.

In auto il telefono usa i dati mobili, quindi serve `https://home.abramo.cloud`: l'indirizzo di rete locale non è raggiungibile.

Per provarla sul PC si usa il **Desktop Head Unit**, installato con SDK Manager (pacchetto *extras;google;auto*):

1. In Android Auto, dal menu ⋮, scegli *Avvia server unità principale*.
2. Esegui `adb forward tcp:5277 tcp:5277`.
3. Avvia `Sdk/extras/google/auto/desktop-head-unit.exe` da una console: senza un terminale da cui leggere comandi si chiude subito.

## Cancello

Il pulsante **Apri cancello** è nella dashboard, nel widget *Comandi* e in auto. Chiede sempre una conferma, poi invia `POST /api/gate/open`.

- **Simulazione**: se il server è in modalità `simulation` risponde `simulated: true` e il cancello non si muove. L'app lo segnala in rosso sotto il pulsante ("SIMULAZIONE: relè non collegato"), nella conferma e nel messaggio finale. In modalità `shelly` l'avviso sparisce da solo.
- **Cronologia aperture** (solo telefono): sotto il pulsante, apre l'elenco dei comandi da `GET /api/gate/log` (ultimi 200), raggruppati per giorno, con ora, utente, dispositivo (nome del token o browser) ed esito: aperto, avviso, errore o rifiutato.
- Sotto il pulsante c'è anche l'ultima apertura: ora e telefono che l'ha comandata.
- Il comando **non viene mai ripetuto automaticamente**: usa una connessione nuova ogni volta e nessun retry. Se la risposta non arriva, l'app avvisa che il cancello potrebbe essersi aperto e chiede di controllare l'ultima apertura prima di riprovare.
- Mostra i messaggi del server così come sono: "attendi 2 s tra due aperture", "impulso già in corso", "relè non raggiungibile".
