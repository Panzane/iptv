# IPTV Player (Android)

Lecteur IPTV pour Android à partir d'une playlist M3U, avec cast vers la TV (Chromecast **et** TV DLNA).

## Fonctionnalités
- **Mises à jour des données** : playlist (si elle vient d'une URL, en Wi-Fi ou Ethernet), notes, classement et titres similaires une fois par semaine ; programmes une fois par jour pour chaque chaîne regardée ou affichée dans la liste du lecteur. « Actualiser », dans les réglages, recharge tout de suite la playlist et les programmes.
- **Playlist** : URL (actualisable), fichier `.m3u` du téléphone, ou identifiants Xtream Codes (serveur / identifiant / mot de passe).
- **Tri automatique** en 3 onglets : TV en direct, Films, Séries.
  - Xtream (`/movie/…`, `/series/…`), `group-title` (VOD, Films, Séries…), motif `S01E02` / `1x02`, extension (`.mp4`, `.mkv`…).
  - Les épisodes sont regroupés par série puis par saison.
- Filtre par catégorie (`group-title`), recherche (sans tenir compte des accents ni de la ponctuation : « spiderman » trouve « Spider-Man »), favoris (étoile, ou appui long sur une affiche) rangés dans leur propre catégorie, en tête de chaque onglet.
  Appui long sur une chaîne favorite, puis « Déplacer », pour changer leur ordre (au doigt, ou avec les flèches de la télécommande) ; le zapping le suit.
- **Notes et descriptions** (facultatif) : note IMDb, description en français, genre, année et durée des films et séries ;
  tri par popularité du moment (par défaut), note, année ou nom, filtre par genre. Les versions publiées contiennent déjà la clé TMDB nécessaire ; sinon, en saisir une (gratuite) dans les réglages (roue dentée).
- **Lecteur** Media3/ExoPlayer : HLS, MPEG-TS, MP4, MKV ; plein écran paysage ; zapping chaîne précédente/suivante dans la catégorie (ou dans les favoris) ; épisode suivant automatique ; reprise des films/épisodes là où on s'était arrêté ; choix des pistes audio/sous-titres ; son MP2/AC3 décodé par FFmpeg si le téléphone ne sait pas le faire (bibliothèque `media3-ffmpeg-decoder` de Jellyfin, licence GPL-3.0).
- **Profils** : chacun a un nom et un avatar (douze au choix), ses favoris, sa progression et ses épisodes vus. « Qui regarde ? » s'affiche à l'ouverture dès qu'il y en a deux ; ensuite, l'avatar en haut à droite permet d'en changer.
  Appui long sur un profil, ou « Gérer les profils », pour le modifier ou le supprimer. La playlist et les réglages sont communs.
- **Export et import des favoris** du profil en cours, dans les réglages : pour les garder ou les passer à un autre profil ou appareil. Le fichier ne contient pas les identifiants de la playlist ; les titres sont retrouvés par leur nom.
- **Synchronisation entre appareils** : profils, favoris, lectures en cours et épisodes vus, par le Wi-Fi et sans serveur. On associe les appareils une fois avec un code (Réglages), puis ils s'échangent leurs nouveautés, chiffrées, quand l'appli y est ouverte en même temps. Avec trois appareils ou plus, chacun transmet aussi celles des autres. Ils doivent utiliser la même playlist.
- **Versions d'un film** : ses copies dans plusieurs langues ou qualités n'ont qu'une affiche ; on choisit la version sur la page du film, qui propose d'abord celle déjà commencée. Elles sont réunies par leur fiche TMDB ou, à défaut, par leur nom et leur année.
- **En cours de lecture** : les films et séries commencés, dans leur propre catégorie « En cours », après les favoris, du plus récent au plus ancien ; une série y reste tant qu'il y a un épisode à suivre. Appui long pour en retirer un.
- **Épisodes à venir** (avec TMDB) : la page d'une série annonce son nouvel épisode et la date du suivant. Dans l'onglet Séries, « À venir » liste, jour par jour, ceux des séries favorites, après ceux sortis depuis deux semaines et pas encore vus, en disant s'ils sont dans la playlist. Dates vérifiées une fois par jour ; ce sont celles du pays d'origine.
- **Suivi des séries** : épisodes vus cochés tout seuls au générique, sur le téléphone comme sur la TV, et reprise au bon épisode ;
  le menu ⋮ d'un épisode permet de le cocher à la main, ou de cocher tout ce qui précède.
- **Programme en cours et suivant** affichés en arrivant sur une chaîne et avec les commandes du lecteur, et programme en cours sous chaque chaîne de la liste, si le fournisseur a un guide (Xtream Codes).
- **Replay** : si le fournisseur le propose (Xtream Codes), chaînes concernées, jours disponibles et émissions passées à revoir, avec pause et avance rapide. Sans guide, une tranche par heure.
- **Android TV** (Shield…) : l'appli apparaît sur l'écran d'accueil et s'utilise entièrement à la télécommande (menu à gauche, cadre blanc autour de la sélection). Pendant une chaîne, haut et bas changent de chaîne, OK affiche les commandes (langue, sous-titres…) et Retour les ferme. Sans les commandes, Retour ouvre la liste des chaînes à gauche, où gauche et droite passent d'une catégorie à l'autre (favoris compris), et qui se referme après 10 secondes sans rien faire ; un second Retour revient à la grille, sur la dernière chaîne regardée. Dans une grille, Retour va sur l'onglet en cours, dans le menu à gauche ; un second Retour quitte l'appli.
- **Mises à jour** : l'appli cherche les nouvelles versions sur GitHub à l'ouverture, puis les télécharge et lance leur installation. Recherche manuelle dans les réglages.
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

### Publier une version
Augmenter `versionCode` et `versionName`, compiler avec `./gradlew assembleRelease` et créer une release GitHub nommée `v<versionName>` contenant l'APK.
Il doit être signé avec la même clé que les précédents, sinon Android refuse la mise à jour. Les versions *debug* ne cherchent pas les mises à jour toutes seules.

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

## Notes et descriptions
- La clé TMDB se saisit dans les réglages, ou s'intègre à la compilation avec `IPTVPLAYER_TMDB_KEY=…` dans `~/.gradle/gradle.properties`.
  Elle est alors lisible dans l'APK. C'est le cas des versions publiées ici, pour que les notes marchent sans rien saisir :
  merci de ne pas réutiliser cette clé ailleurs, et d'en créer une (gratuite) pour compiler ta propre version.
- Les noms des épisodes viennent aussi de TMDB, en français ou à défaut en anglais, saison par saison quand on ouvre une série.
  Si la playlist numérote les saisons autrement que TMDB, ils peuvent manquer ou être décalés.
- IMDb n'a pas d'API gratuite. L'appli identifie donc chaque titre sur [TMDB](https://www.themoviedb.org) (description, genres, identifiant IMDb),
  puis lit sa note dans le [fichier de notes publié par IMDb](https://developer.imdb.com/non-commercial-datasets/) (9 Mo, retéléchargé au bout d'une semaine).
  Les deux sources sont réservées à un **usage personnel et non commercial**.
- Au premier lancement, toute la playlist est analysée en arrière-plan, tant que l'appli est ouverte, et en Wi-Fi seulement sauf demande contraire.
  L'analyse reprend où elle s'était arrêtée ; les titres introuvables sont recherchés à nouveau après 30 jours.
- Seuls les titres nettoyés sont envoyés à TMDB, jamais l'adresse de la playlist. Un titre ambigu ou mal orthographié peut rester sans fiche.
- Un appui sur un film ou une série ouvre sa page : image, description, lecture (ou reprise du dernier épisode commencé),
  épisodes et titres similaires. Ceux-ci sont les recommandations de TMDB présentes
  dans la playlist, complétées par les mieux notés des mêmes genres ; ils se limitent aux titres déjà analysés.
- Les affiches viennent aussi de TMDB, et de la playlist quand TMDB n'en a pas (celles d'IMDb ne sont pas réutilisables).
- « Populaires » suit les tendances de la semaine sur TMDB (500 films et 500 séries, mises à jour chaque semaine), puis l'ordre de la playlist.
  Les classements de popularité d'IMDb (moviemeter, tvmeter) ne sont pas dans ses fichiers publics, et IMDb interdit de les extraire de son site.
- « Mieux notés » tient compte du nombre de votes : un 10/10 donné par 5 personnes ne passe pas devant un classique.

## Organisation du code (`app/src/main/java/com/panzane/iptv`)
- `data/M3uParser.kt` — parseur M3U en streaming + classification live/film/série
- `data/Models.kt` — `Entry`, `Series`, `Library`
- `data/PlaylistRepository.kt` — téléchargement/import, cache local
- `data/Profiles.kt`, `data/UserData.kt` — profils, et favoris, positions de reprise et épisodes vus de chacun
- `data/TitleRepository.kt` — analyse des films et séries en arrière-plan ; `TitleStore.kt` les garde en base locale
- `data/TitleQuery.kt` — nom et année à rechercher, à partir d'un titre de playlist (`Dune (MULTI) FHD 2021`)
- `data/TmdbClient.kt`, `data/ImdbRatings.kt` — recherche sur TMDB et lecture du fichier de notes IMDb
- `data/Updater.kt` — recherche, téléchargement et installation des nouvelles versions
- `cast/CastHub.kt` — point d'entrée unique Chromecast + DLNA (découverte, connexion, contrôle)
- `cast/StreamRelay.kt`, `cast/RelayService.kt` — relais HTTP téléphone → TV, et service qui le garde actif écran éteint
- `cast/Tracks.kt` — lecture et choix des pistes audio/sous-titres dans les flux relayés (MKV, MP4, MPEG-TS)
- `cast/Dlna.kt` — découverte SSDP et client SOAP AVTransport/RenderingControl
- `ui/SettingsScreen.kt` — menu des réglages, une page par sujet
- `ui/RemoteUi.kt` — navigation à la télécommande : cadre de sélection, défilement, retour au dernier élément ouvert
- `ui/` — écrans Compose (configuration, accueil à onglets, film, série, lecteur/télécommande, bouton de cast)

## Licence
[GPL-3.0](LICENSE), comme le décodeur audio `media3-ffmpeg-decoder` intégré à l'appli.
