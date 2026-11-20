# MirrorForge

Creative-Mirror eines Survival-Servers zum Testen. Builds werden automatisch als
Litematic exportiert, liegen auf Survival direkt an der richtigen Position und
lassen sich im Spiel mit anderen Spielern teilen.

> Status: Phase 1 (Chunk-Sync) gebaut und lokal getestet. Einrichtung:
> [`docs/setup-phase1.md`](docs/setup-phase1.md)
>
> Bauen: `./gradlew build` (braucht ein JDK 21)

Der ausführliche Plan steht in [`docs/plan.md`](docs/plan.md).
Entscheidungen und Rahmenbedingungen stehen in [`docs/decisions.md`](docs/decisions.md).

## Bausteine

| Modul         | Läuft auf          | Aufgabe                                                        |
|---------------|--------------------|----------------------------------------------------------------|
| `core`        | –                  | Gemeinsamer Code: Litematic-Writer, Block-Vergleich, Protokoll |
| `mirrorlink`  | Survival (Server)  | Geänderte Chunks erfassen und an den Mirror senden             |
| `mirrorforge` | Mirror (Server)    | Chunks übernehmen, Projekt-Zonen, Export, Bibliothek           |
| `client`      | Spieler (Client)   | Bibliothek-Menü, Download, Auto-Platzierung in Litematica      |

Alle Texte, die Spieler sehen (Befehle, Menüs, Meldungen), sind auf Englisch.

## Roadmap

0. Mirror aufsetzen (Server-Split, Zusatz-Port, erster Klon)
1. Verbindungstest, dann Chunk-Sync über den Zusatz-Port
2. Projekt-Zonen und Litematic-Export mit Koordinaten
3. Auto-Platzierung in Litematica (Client)
4. Delta-Export gegenüber der Survival-Basis
5. Teilen: Bibliothek, `/share`, `/library`
6. Extras: SFTP-Fallback, Zonen-Vorschläge, Web-Seite
