# Laver Store

Laver Store liste automatiquement les applications publiées sur le GitHub de
`clemlaver-coder` et les installe en un clic.

- Version PC Windows : `LaverStore.exe` (un seul fichier, aucune installation).
- Version Android : `LaverStore.apk`.

L'interface s'inspire du Play Store : une liste claire d'applications et, en
cliquant sur une application, une page de description avec ses captures
d'écran (ou un encadré « Aucune capture d'écran » si le dépôt n'en a pas) et
son README GitHub.

Laver Store ne s'affiche pas dans sa propre liste et se met à jour tout seul :

- sur Android, il repère les applications du Store déjà installées sur le
téléphone : bouton « Ouvrir » si elles sont à jour, « Mettre à jour » sinon.
Une notification prévient quand une nouvelle version d'une application
installée est publiée (vérification toutes les 6 heures et au démarrage) ;
- sur PC, il retient les applications Windows installées par Laver Store et
propose aussi les mises à jour. Une nouvelle version de Laver Store s'installe
automatiquement au démarrage (téléchargement, remplacement du fichier et
redémarrage).

## Aperçu

![Liste des applications](captures/apercu-pc-liste.webp)

![Page de description](captures/apercu-pc-detail.webp)

## Télécharger

Les deux fichiers sont dans les [releases](../../releases/latest) et dans le
dossier `dist/`.

- **Windows** : lancez `LaverStore.exe`. Une fenêtre s'ouvre avec la liste des
  applications. Cliquez sur « Installer » :
  - pour une application Android, l'APK est copié dans `Téléchargements` et
    le dossier s'ouvre ;
  - pour une application Windows, le fichier est téléchargé puis lancé
    (un installateur « Setup » est lancé en mode silencieux `/S`).
- **Android** : copiez `LaverStore.apk` sur le téléphone, ouvrez-le et
  autorisez l'installation depuis cette source. Dans l'application, cliquez
  sur « Installer » : Android demande une confirmation, puis installe l'APK.

Windows SmartScreen peut afficher un avertissement, car le fichier n'est pas
signé. Cliquez sur « Informations complémentaires » puis « Exécuter quand
même ».

## Comment ça marche

L'application interroge l'API GitHub :

1. `GET /users/clemlaver-coder/repos` pour lister les dépôts.
2. `GET /repos/clemlaver-coder/<dépôt>/releases/latest` pour trouver la
   dernière version publiée.

Seuls les fichiers d'une release dont le nom finit par `.apk` ou `.exe` sont
affichés. Si une release contient à la fois un APK de debug et un APK de
release, l'APK de debug est ignoré.

Pour chaque application, Laver Store lit aussi le `README.md` du dépôt (via
`raw.githubusercontent.com`) : la page de description affiche le texte du
README et les images qu'il contient comme captures d'écran. Les images
jointes à la release (`.png`, `.jpg`, `.jpeg`, `.webp`, `.gif`) sont aussi
utilisées comme captures.

Sur Android, Laver Store lit aussi la liste des applications installées (nom et
version) pour reconnaître celles qui viennent du Store. La version de Laver
Store lui-même est comparée à la dernière release : si une version plus récente
existe, il propose la mise à jour (Android 13 ou plus récent demande
l'autorisation d'afficher des notifications).

Sans jeton GitHub, l'API limite à 60 requêtes par heure et par adresse IP
(environ 8 requêtes par chargement). La liste est gardée en mémoire pendant
5 minutes.

Pour qu'une application apparaisse dans Laver Store, publiez une release
GitHub avec un fichier `.apk` ou `.exe` joint.

## Structure

- `pc/` : application Windows en Go, sans dépendance externe.
  Interface HTML intégrée (`pc/ui/index.html`), serveur local sur
  `127.0.0.1`.
- `android/` : application Android en Java natif, compilée sans Gradle
  (`android/build-apk.sh`).
- `dist/` : fichiers prêts à installer.
- `captures/` : captures d'écran utilisées dans ce README (donc affichées
  dans la fiche de Laver Store).

## Compiler

### PC

Avec Go 1.23 ou plus récent :

```sh
cd pc
go build -ldflags "-H windowsgui -s -w" -o ../dist/LaverStore.exe .
```

`LaverStore.exe` accepte un argument facultatif : un port (`3001`) ou une
adresse (`127.0.0.1:3001`). Sans argument, il choisit un port libre sur
`127.0.0.1`.

### Android

Il faut le SDK Android (`aapt2`, `d8`, `apksigner`, `zipalign`), un JDK 17 et
`zip`. Le script lit les chemins dans les variables `ANDROID_SDK` (ou
`ANDROID_HOME`) et `JAVA_HOME`, puis signe l'APK avec le keystore
`android/keystore/laverstore.jks` (versionné pour que GitHub Actions signe
avec la même clé ; mot de passe `laverstore`).

```sh
bash android/build-apk.sh
```

### Publication automatique

`.github/workflows/release.yml` compile `LaverStore.exe` et `LaverStore.apk`
à chaque poussée sur `main`, puis joint les deux fichiers à la release
`v1.1.0`. Pour une nouvelle version, changez `RELEASE_TAG` dans ce fichier
et `versionName`/`versionCode` dans `android/AndroidManifest.xml`, ainsi que
`appVersion` dans `pc/main.go`.
