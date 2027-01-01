# Laver Store

Laver Store liste automatiquement les applications publiées sur le GitHub de
`clemlaver-coder` et les installe en un clic.

- Version PC Windows : `LaverStore.exe` (un seul fichier, aucune installation).
- Version Android : `LaverStore.apk`.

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

Il faut le SDK Android (`aapt2`, `d8`, `apksigner`, `zipalign`) et un JDK 17.
Le script lit les chemins dans les variables `SDK` et `JAVA_HOME`, puis signe
l'APK avec le keystore `android/keystore/laverstore.jks` (non versionné).

```sh
bash android/build-apk.sh
```
