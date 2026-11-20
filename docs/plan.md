# MirrorForge – Projektplan

Ein Creative-Spiegel des Survival-Servers zum Testen. Builds werden automatisch
als Litematic gespeichert, liegen auf Survival schon an der richtigen Position
und lassen sich mit anderen Spielern teilen.

> Stand: 18.11.2026 · Entwurf · noch kein Code

## Rahmenbedingungen

| | |
|---|---|
| **Version** | Minecraft 1.21.10, Fabric auf beiden Servern |
| **Hosting** | Kinetic Hosting, 8-GB-Plan gesplittet: Survival 6 GB / 400 % CPU / ~38,6 GB, Mirror 2 GB / 200 % CPU / 20 GB |
| **Weltgröße** | ca. 10 GB, deshalb Deltas statt Voll-Kopien |
| **Zusatz-Port** | funktioniert (Nummer wird zufällig vergeben) |
| **Client-Mod** | erlaubt, wird für Platzieren und Teilen genutzt |

## Inhalt

1. [Überblick](#1-überblick)
2. [Architektur](#2-architektur)
3. [Baustein 1: Mirror & Sync](#3-baustein-1-mirror--sync)
4. [Baustein 2: Automatische Litematics](#4-baustein-2-automatische-litematics)
5. [Baustein 3: Teilen](#5-baustein-3-teilen)
6. [Befehle](#6-befehle)
7. [Code-Struktur](#7-code-struktur)
8. [Roadmap](#8-roadmap)
9. [Risiken & offene Punkte](#9-risiken--offene-punkte)

---

## 1. Überblick

Das Projekt besteht aus drei Bausteinen, die aufeinander aufbauen:

1. **Mirror & Sync:** Ein zweiter Server enthält eine Kopie der Survival-Welt im
   Creative-Modus. Änderungen auf Survival kommen laufend nach, aber nie in die
   andere Richtung.
2. **Automatische Litematics:** Was du auf dem Mirror baust, wird als
   `.litematic` gespeichert, zusammen mit den Welt-Koordinaten. Weil der Mirror
   dieselben Koordinaten hat wie Survival, liegt die Schematic auf Survival
   sofort an der richtigen Stelle.
3. **Teilen:** Fertige Builds landen in einer Bibliothek. Mitspieler können sie
   im Spiel durchsuchen und laden, auf beiden Servern.

Alle Texte, die Spieler sehen (Befehle, Menüs, Meldungen), sind auf Englisch.

## 2. Architektur

Es gibt drei Mods und eine Bibliothek, die auf dem Mirror liegt.

```mermaid
flowchart LR
    subgraph S["Kinetic-Split · Survival · 6 GB"]
        ML["MirrorLink (Server-Mod)<br/>merkt sich geänderte Chunks<br/>schickt sie an den Mirror<br/>reicht die Bibliothek weiter"]
    end
    subgraph M["Kinetic-Split · Mirror (Creative) · 2 GB"]
        MF["MirrorForge (Server-Mod)<br/>übernimmt Chunks<br/>Projekt-Zonen, Litematic-Export<br/>speichert die Bibliothek"]
    end
    C["MirrorForge Client (Client-Mod)<br/>Bibliothek, Download<br/>Auto-Platzierung in Litematica"]

    ML -- "Chunks über Zusatz-Port" --> MF
    MF -- "Bibliothek" --> ML
    C --- ML
    C --- MF
```

Die Client-Mod kann später ein Modul der All-in-one-Client-Mod werden.

> **Grundregel:** Daten fließen nur von Survival zum Mirror. MirrorLink hat
> keine Funktion, die auf Survival Blöcke ändert. Ein Fehler auf dem Mirror
> kann die Survival-Welt also nicht beschädigen.

### Server-Split (8 GB)

Statt einen zweiten Plan zu kaufen, wird der vorhandene 8-GB-Plan bei Kinetic in
zwei Server gesplittet. Survival bekommt den Großteil, weil dort weiterhin große
Farmen laufen sollen.

Beim Split lassen sich RAM, CPU (600 % = 6 Kerne) und Speicherplatz (60 GB)
aufteilen.

| Server | RAM gesamt | Minecraft can use | Available to Java | CPU | Speicher |
|---|---|---|---|---|---|
| **Survival** („GulaschFriteuse“) | 6 GB | **5 GB** | 1 GB | **400 %** | **~38,6 GB** |
| **Mirror** („Mirror CMP“) | 2 GB | **1,5 GB** | 0,5 GB | 200 % | 20 GB |

So ist es im Panel eingestellt (Stand 18.11.2026), beide Server mit Aikar-Flags
aus dem Flag Builder. Geplant waren 450/150 % CPU und 35/25 GB, die tatsächliche
Aufteilung passt aber auch: 20 GB reichen für den Mirror, wenn der erste Klon
nicht als Archiv und entpackt gleichzeitig dort liegt.

- **CPU:** Farmen brauchen vor allem CPU. Minecraft rechnet die Spielwelt auf
  einem Kern, die übrigen Kerne braucht es für Chunk-Laden, Garbage Collector,
  Netzwerk und das Komprimieren von MirrorLink. Der Mirror kommt mit 1,5 Kernen
  aus, solange dort wenige Spieler bauen.
- **Speicher Survival:** 10 GB Welt plus Platz zum Wachsen, für Logs und lokale
  Backups.
- **Speicher Mirror:** 10 GB geklonte Welt. Beim ersten Klon liegen kurz das
  Backup-Archiv und die entpackte Welt gleichzeitig dort, also etwa 15–20 GB.
  Die Basis und die Bibliothek sind klein.

- **Minecraft can use** ist der Java-Heap: Chunks, Entities, Farmen. Ist er zu
  klein, laggt der Server oder meldet „OutOfMemoryError“.
- **Available to Java** ist der Puffer für Java selbst (Threads, Netzwerk,
  Garbage Collector). Ist er zu klein, beendet der Host den Server ohne
  Fehlermeldung.
- Survival bekommt damit 5 GB statt bisher 2 GB für Minecraft. Farmen brauchen
  vor allem CPU, mehr RAM hilft bei Lag dann kaum noch.
- Der Mirror läuft mit `view-distance` 6–8 und `simulation-distance` 4–6. Für
  längere Raten-Tests großer Farmen kann man kurz auf 5/3 umverteilen.
- Beide Server laufen sehr wahrscheinlich auf derselben Maschine. Das macht den
  Sync schnell.
- Startparameter: auf beiden Servern die Aikar-Flags aktivieren. Auf Survival
  zusätzlich Lithium (schnellere Spiellogik, Farmen bleiben wie in Vanilla) und
  FerriteCore (spart RAM).

| Anzeichen | Ursache | Lösung |
|---|---|---|
| Server stürzt ohne Meldung ab („killed“) | Puffer zu klein | 0,25 GB von „Minecraft can use“ zu „Available to Java“ verschieben |
| „OutOfMemoryError“ oder lange Lag-Spitzen | Heap zu klein | Mirror: View-Distance senken. Survival: Split auf 6,5/1,5 ändern |

## 3. Baustein 1: Mirror & Sync

### Erster Klon

- Ein Backup der Survival-Welt aus dem Kinetic-Panel herunterladen und auf den
  Mirror hochladen (einmalig ca. 10 GB).
- Der Mirror nutzt denselben Seed und alle drei Dimensionen.
- Beim Klonen merkt sich MirrorForge den Ausgangszustand als **Basis**. Die
  braucht später der Delta-Export.

### Laufender Sync über den Zusatz-Port

1. Im Kinetic-Panel des Mirrors einen Zusatz-Port öffnen und die Nummer in
   beide Configs eintragen.
2. MirrorLink auf Survival baut die Verbindung von sich aus auf. Survival
   braucht dafür keinen eigenen Port.
3. Wenn Minecraft auf Survival einen Chunk speichert, nimmt MirrorLink genau
   diese Daten und schickt sie komprimiert an den Mirror. Es wird nur
   übertragen, was sich wirklich geändert hat. Das Komprimieren läuft in einem
   eigenen Thread, damit die Farmen nicht laggen.
4. Ist der Mirror gerade nicht erreichbar, sammelt MirrorLink die geänderten
   Chunks und schickt sie später nach.

**Wann synchronisiert wird** (einstellbar): fast live bei jedem Speichern, nach
Zeitplan (z. B. stündlich) oder nur per Befehl.

### Sicherheit der Verbindung

- Beide Configs enthalten einen gemeinsamen geheimen Schlüssel, und jede
  Nachricht wird damit signiert.
- Wer den offenen Port findet, aber den Schlüssel nicht kennt, wird abgewiesen.
- Der Mirror nimmt nur Chunk-Daten an und kann Survival keine Befehle schicken.

### Regeln beim Übernehmen

| Situation auf dem Mirror | Was passiert mit dem neuen Chunk |
|---|---|
| Normaler Chunk, nicht geladen | Wird direkt in die Welt geschrieben. |
| Ein Spieler steht gerade dort | Wartet, bis der Chunk entladen ist, dann wird er übernommen. |
| Chunk liegt in einer Projekt-Zone | Wird **nicht** in die Welt geschrieben, damit dein Build bleibt. Nur die Basis wird aktualisiert. |

### Creative-Profil des Mirrors

- Gamemode Creative für alle, eigene Whitelist und OP-Liste.
- Gamerules zum Testen: kein Mob-Spawn, fester Tag, kein Wetter (jeweils
  abschaltbar).
- Spieler-Inventare von Survival werden nicht übernommen.
- Ressourcen: wenige Spieler, keine Mobs, deshalb reichen die 2 GB aus dem
  Split.
- Wenn keiner baut, kann der Mirror gestoppt werden. Survival sammelt die
  geänderten Chunks und schickt sie nach, sobald der Mirror wieder läuft.

> **Fallback:** Falls die direkte Verbindung einmal nicht geht, kann der Mirror
> geänderte Region-Dateien auch per SFTP von Survival holen. Das ist gröber
> (ganze Region-Dateien statt einzelner Chunks), kommt aber ohne Port aus. Es
> ist als spätere Option geplant und wird nicht zuerst gebaut.

## 4. Baustein 2: Automatische Litematics

### Projekt-Zonen

- Du legst eine Zone an, z. B. mit `/project create iron-farm` und zwei Ecken
  (per Wand-Item oder Befehl).
- Eine Zone ist zugleich ein Schutzbereich: Der Sync überschreibt dort nichts.
- Später optional: Die Mod schlägt Zonen selbst vor, wenn sich an einer Stelle
  viele Block-Änderungen häufen. Ein Vorschlag wird erst durch Bestätigung zur
  Zone.

### Export

- Ein eigener Writer erzeugt echte `.litematic`-Dateien im Format, das
  Litematica für 1.21.10 erwartet.
- Inhalt: Blöcke, optional Block-Entities (Truhen, Schilder,
  Spawner-Einstellungen) und Entities (Item-Frames, Rüstungsständer).
- Wann exportiert wird: per Befehl, automatisch in festen Abständen oder beim
  Verlassen der Zone.
- Jeder Export wird eine neue Version (`v1`, `v2`, …), ältere Stände bleiben
  abrufbar.

### Richtige Position auf Survival

Eine Litematic-Datei speichert nicht, wo in der Welt sie hingehört. Deshalb gibt
es zwei Teile:

- **Begleitdatei** zu jedem Export mit Welt, Dimension, Ursprungs-Koordinaten
  (z. B. `X 1024 · Y 64 · Z −512`), Größe, Autor und Version. Die Koordinaten
  stehen zusätzlich in der Beschreibung der Schematic.
- Die **Client-Mod** liest das und legt in Litematica automatisch die
  Platzierung genau dort an. Du lädst den Build, und er steht auf Survival schon
  an der richtigen Stelle.
- Ohne Client-Mod zeigt der Chat die Koordinaten an, und man setzt die
  Platzierung von Hand.

### Delta-Export

Normalerweise landet alles in der Zone in der Schematic, auch Gras, Stein und
Bäume, die schon vorher da waren. Der Delta-Export vergleicht jeden Block mit
der Basis von Survival und nimmt nur Unterschiede auf.

| Block in der Zone | Im Delta-Export? |
|---|---|
| Gleich wie auf Survival | Nein, bleibt leer |
| Neu gesetzt oder ersetzt | Ja |
| Abgebaut (vorher Stein, jetzt Luft) | Ja, als „hier muss Luft hin“ (abschaltbar) |

Ergebnis: Die Materialliste zeigt nur, was du wirklich besorgen musst.
Litematica zeigt auf Survival nur, was noch zu tun ist, und die Dateien sind
kleiner.

**Beispiel:** Du baust eine Farm in einen Hügel und gräbst dafür einen Teil weg.
Der normale Export enthält den ganzen Hügel, der Delta-Export nur die Farm und
die Stellen, die ausgegraben werden müssen.

Weil der Sync die Basis auch in Projekt-Zonen aktuell hält, stimmt der Vergleich
auch dann, wenn auf Survival inzwischen jemand in der Nähe gebaut hat.

## 5. Baustein 3: Teilen

- **Speicherort:** Die Bibliothek liegt auf dem Mirror. MirrorLink reicht sie
  über dieselbe Verbindung an Survival weiter, also kommst du von beiden Servern
  aus dran.
- **Einträge:** Name, Autor, Beschreibung, Tags, Größe, Materialliste,
  Vorschaubild, Version und Koordinaten.
- **Sichtbarkeit:** private, bestimmte Spieler oder Gruppen, oder public.
- **Herunterladen:** Die Client-Mod lädt die Datei in Stücken über einen
  Fabric-Netzwerkkanal direkt in den Litematica-Ordner und platziert sie an der
  richtigen Stelle.
- **Grenzen:** Maximale Größe pro Datei und Speicherplatz pro Spieler. Admins
  können Einträge ausblenden oder löschen.
- **Später optional:** Eine kleine Webseite mit Download-Links für Leute ohne
  Client-Mod.

## 6. Befehle

Erster Entwurf, die Namen können sich noch ändern.

| Befehl | Server | Was er macht |
|---|---|---|
| `/mirror status` | beide | Verbindung, letzter Sync, wartende Chunks |
| `/mirror sync` | Survival | Sync sofort auslösen |
| `/mirror pause` / `resume` | Survival | Sync anhalten oder fortsetzen |
| `/project create <name>` | Mirror | Zone aus der aktuellen Auswahl anlegen |
| `/project list` | Mirror | Eigene Zonen anzeigen |
| `/project export <name> [--delta]` | Mirror | Litematic erzeugen, optional als Delta |
| `/project delete <name>` | Mirror | Zone entfernen (der Build bleibt stehen) |
| `/share <name> <player\|group\|public>` | beide | Build freigeben |
| `/unshare <name> [player]` | beide | Freigabe zurücknehmen |
| `/library` | beide | Bibliothek öffnen (mit Client-Mod als Menü) |

## 7. Code-Struktur

Ein Gradle-Projekt in Java mit mehreren Modulen, damit gemeinsamer Code nur
einmal existiert:

```
mirrorforge/
├─ core/            gemeinsam: Litematic-Writer, Block-Vergleich, Protokoll, Signatur
├─ mirrorlink/      Server-Mod für Survival (Chunks erfassen und senden)
├─ mirrorforge/     Server-Mod für den Mirror (empfangen, Zonen, Export, Bibliothek)
└─ client/          Client-Mod (Bibliothek-Menü, Download, Auto-Platzierung)
```

## 8. Roadmap

Jede Phase endet mit etwas, das man benutzen kann.

### Phase 0 – Mirror aufsetzen
- ✅ 8-GB-Plan gesplittet: Survival 6 GB (5/1), 400 % CPU, ~38,6 GB; Mirror
  2 GB (1,5/0,5), 200 % CPU, 20 GB; beide mit Aikar-Flags
- Auf dem Mirror den Zusatz-Port öffnen
- Erster Klon per Panel-Backup, Creative-Profil einrichten

**Fertig, wenn:** Man auf dem Mirror in einer Kopie der Survival-Welt im
Creative-Modus spielen kann.

### Phase 1 – Verbindung & Chunk-Sync
- ✅ MirrorLink: geänderte Chunks und Entities erfassen, signiert senden, Outbox
  übersteht Neustarts
- ✅ MirrorForge: annehmen, Eingangskorb, nur in nicht geladene Chunks einspielen
- ✅ `/mirror status`, `sync`, `pause`, `resume`
- ✅ Lokal mit zwei Fabric-Servern getestet, Anleitung in
  [`setup-phase1.md`](setup-phase1.md)
- ✅ Auf den echten Kinetic-Servern getestet. Verbindung über die interne
  Adresse des Mirrors, weil die öffentliche IP zwischen den beiden Servern nicht geht

**Fertig, wenn:** Ein Block, der auf Survival abgebaut wird, kurz danach auch
auf dem Mirror fehlt.

### Phase 2 – Projekt-Zonen & Export
- Zonen anlegen, die als Schutz vor dem Sync dienen
- Litematic-Writer plus Begleitdatei mit Koordinaten, Versionen

**Fertig, wenn:** Eine exportierte Datei in Litematica lädt und dasselbe zeigt
wie der Build auf dem Mirror.

### Phase 3 – Auto-Platzierung
- Client-Mod liest die Begleitdatei und legt die Platzierung in Litematica an

**Fertig, wenn:** Der Build auf Survival ohne Zutun an der richtigen Stelle
erscheint.

### Phase 4 – Delta-Export
- Vergleich mit der Basis, nur Unterschiede exportieren
- Option für „hier muss Luft hin“

**Fertig, wenn:** Die Materialliste nur die wirklich neuen Blöcke enthält.

### Phase 5 – Teilen
- Bibliothek auf dem Mirror, Zugriff von beiden Servern
- `/share`, `/library`, Menü in der Client-Mod, Rechte und Grenzen

**Fertig, wenn:** Ein Mitspieler deinen Build auf Survival findet, lädt und an
der richtigen Stelle sieht.

### Phase 6 – Extras
- SFTP-Fallback für den Sync
- Automatische Zonen-Vorschläge
- Webseite für die Bibliothek

Optional, nach Bedarf.

## 9. Risiken & offene Punkte

| Punkt | Status | Was wir tun |
|---|---|---|
| Zusatz-Port auf Kinetic | ✅ geklärt | Funktioniert. Die Nummer ist zufällig und kommt in die Config. |
| Teilt der Split auch CPU und Speicherplatz? | ✅ geklärt | Ja: RAM, CPU (600 %) und 60 GB Speicher sind aufteilbar. Aufteilung siehe Server-Split. Der Mirror bremst Survival damit nicht. |
| 2 GB auf dem Mirror sind knapp | 📋 eingeplant | Kleine View-Distance, keine Mobs. Für große Farm-Tests kurz auf 5/3 umverteilen. |
| Ausgehende Verbindung von Survival zum Mirror | ✅ geklärt | Funktioniert über die interne Adresse des Mirrors (z. B. 172.18.0.x), nicht über die öffentliche IP. |
| Chunk-Loader auf dem Mirror | 👀 beobachten | Dauerhaft geladene Chunks (Forceload, Portal-Loader) werden nie eingespielt. Bei Bedarf Loader auf dem Mirror abschalten. |
| Litematica für 1.21.10 | ✅ geklärt | Läuft bei dir und deinen Freunden auf 1.21.10. Gegen genau diese Version wird die Auto-Platzierung gebaut. |
| Genaues Dateiformat (DataVersion) | ❓ offen | Beim Bau des Writers für 1.21.10 nachsehen und mit echten Litematica-Dateien vergleichen. |
| Sync überschreibt Creative-Builds | 📋 eingeplant | Projekt-Zonen sind geschützt, geladene Chunks werden erst nach dem Entladen übernommen. |
| Größe der Welt | 📋 eingeplant | Nur ein Voll-Klon am Anfang, danach nur Deltas. |
| Zukünftige Minecraft-Updates | 👀 beobachten | Beide Server und alle Clients müssen auf derselben Version sein. Mods bei jedem Update anpassen. |

---

MirrorForge ist ein Arbeitstitel. Programmiert wird erst nach deinem Okay,
angefangen mit Phase 0 und der Test-Mod aus Phase 1.
