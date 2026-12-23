# IPTV Player (Android)

Lecteur IPTV pour Android à partir d'une playlist M3U, avec cast vers la TV (Chromecast **et** TV DLNA).

## Fonctionnalités
- **Playlist** : URL (actualisable), fichier `.m3u` du téléphone, ou identifiants Xtream Codes (serveur / identifiant / mot de passe).
- **Tri automatique** en 3 onglets : TV en direct, Films, Séries (+ Favoris).
  - Xtream (`/movie/…`, `/series/…`), `group-title` (VOD, Films, Séries…), motif `S01E02` / `1x02`, extension (`.mp4`, `.mkv`…).
  - Les épisodes sont regroupés par série puis par saison.
- Filtre par catégorie (`group-title`), recherche (sans accents), favoris (étoile, ou appui long sur une affiche).
- **Lecteur** Media3/ExoPlayer : HLS, MPEG-TS, MP4, MKV ; plein écran paysage ; zapping chaîne précédente/suivante dans la catégorie ; épisode suivant automatique ; reprise des films/épisodes là où on s'était arrêté ; choix des pistes audio/sous-titres ; son MP2/AC3 décodé par FFmpeg si le téléphone ne sait pas le faire (bibliothèque `media3-ffmpeg-decoder` de Jellyfin, licence GPL-3.0).
- **Cast** (bouton en haut de chaque écran) :
  - **Google Cast** : Chromecast, Google TV, Android TV, TV avec Chromecast intégré (Default Media Receiver, rien à enregistrer chez Google).
  - **DLNA/UPnP** : la plupart des TV Samsung, LG, Sony, Philips… (découverte SSDP, contrôle AVTransport).
  - Télécommande : lecture/pause, ±10/30 s, barre de progression, volume, stop, choix de la langue et des sous-titres, « Regarder sur le téléphone » (reprend au même endroit).

## Compiler
```bash
./gradlew assembleDebug       # → app/build/outputs/apk/debug/iptv-player-0.2.0-debug.apk
./gradlew testDebugUnitTest   # tests du parseur M3U
M3U_FILE=/chemin/playlist.m3u STATS_OUT=stats.txt ./gradlew testDebugUnitTest --rerun   # statistiques sur une vraie playlist
```
Installer sur le téléphone : `adb install -r app/build/outputs/apk/debug/iptv-player-0.2.0-debug.apk`

## Limites connues du cast
- Le **Chromecast** (Default Media Receiver) lit HLS (`.m3u8`) et MP4, **pas le MPEG-TS brut** ni toujours le MKV.
  Pour les chaînes Xtream en `.ts`, l'appli demande automatiquement la version `.m3u8` au serveur
  (et revient au flux d'origine si ça échoue). Avec les identifiants Xtream, choisir le format **HLS**.
- En DLNA comme en Chromecast, le flux passe par le téléphone (`StreamRelay`), car beaucoup de serveurs IPTV sont mal acceptés par les TV :
  il doit rester allumé et sur le même Wi-Fi. Le TS et le MP4 passent en général, le MKV dépend du modèle.
- **Langue pendant le cast** : les pistes alternatives d'un flux HLS sont changées par le Chromecast lui-même. Pour le MPEG-TS, le MKV et le MP4,
  le relais met en avant la piste choisie puis relance la lecture au même endroit (quelques secondes de coupure).
  Un MP4 dont l'index (`moov`) est à la fin du fichier n'est pas pris en charge.
- **Sous-titres pendant le cast** : le Chromecast n'affiche que ceux d'un flux HLS, pas ceux intégrés à un MKV/MP4 ;
  en DLNA, l'affichage dépend de la TV. Les sous-titres DVB/télétexte des chaînes ne sont pas proposés.
- Beaucoup de fournisseurs limitent le nombre de connexions simultanées : arrête la lecture sur le téléphone avant de caster (l'appli le fait toute seule).

## Organisation du code (`app/src/main/java/com/flaxeo/iptv`)
- `data/M3uParser.kt` — parseur M3U en streaming + classification live/film/série
- `data/Models.kt` — `Entry`, `Series`, `Library`
- `data/PlaylistRepository.kt` — téléchargement/import, cache local, favoris, positions de reprise
- `cast/CastHub.kt` — point d'entrée unique Chromecast + DLNA (découverte, connexion, contrôle)
- `cast/StreamRelay.kt`, `cast/RelayService.kt` — relais HTTP téléphone → TV, et service qui le garde actif écran éteint
- `cast/Tracks.kt` — lecture et choix des pistes audio/sous-titres dans les flux relayés (MKV, MP4, MPEG-TS)
- `cast/Dlna.kt` — découverte SSDP et client SOAP AVTransport/RenderingControl
- `ui/` — écrans Compose (configuration, accueil à onglets, série, lecteur/télécommande, bouton de cast)

## Licence
[GPL-3.0](LICENSE), comme le décodeur audio `media3-ffmpeg-decoder` intégré à l'appli.
