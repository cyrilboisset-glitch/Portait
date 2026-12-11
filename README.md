# PostFocus

Application Android native (Kotlin, Jetpack Compose, CameraX + Camera2 interop) : on photographie net,
puis on choisit **après coup** le plan net et l'ouverture simulée (f/1,4 → f/16). Portrait, paysage, macro.
Interface en français, 100 % hors ligne, **seule permission : CAMERA**. Cible : Xiaomi 14T, Android 16.

> Le README est complété à chaque étape. État : étapes 1 (diagnostic), 2 (capture), 3 (profondeur), 4 (éditeur de flou) 5 (mode macro) et 6 (DNG optionnel).

## Modèle de profondeur (Depth Anything V2 Small)

Le modèle n'est **pas** dans le dépôt (≈ 99 Mo) ; sans lui l'application fonctionne mais ne peut pas estimer la
profondeur (le message « Modèle de profondeur absent » s'affiche et l'éditeur propose un repli très simple).

- **Modèle** : Depth Anything V2 *Small*, licence **Apache-2.0** (les versions Base/Large/Giant sont CC-BY-NC : à éviter).
- **Où le récupérer** : Hugging Face, dépôt `onnx-community/depth-anything-v2-small`, fichier `onnx/model.onnx` (float32).
  Alternative : `onnx/model_quantized.onnx` (plus léger, qualité à vérifier).
- **Où le placer** : `app/src/main/assets/models/depth_anything_v2_small.onnx` (nom exact), **avant** de compiler.
- **Script** : `./scripts/fetch_model.sh` (ou `./scripts/fetch_model.sh quantized`) télécharge et place le fichier.
  Sans le script : télécharger le fichier à la main depuis la page du dépôt, le renommer, le déposer dans `assets/models/`.
- Variante « je fabrique moi-même l'ONNX » : `pip install optimum[exporters]` puis
  `optimum-cli export onnx --model depth-anything/Depth-Anything-V2-Small-hf --task depth-estimation modele/`
  (entrée float32 `pixel_values`, sortie `predicted_depth` ; garder des entrées/sorties float32).
- Le fichier est ignoré par git (`.gitignore`). Au premier calcul, l'application le copie dans son stockage interne.

## Compilation

Prérequis : JDK 17 ou plus, SDK Android (plateforme 36 + build-tools) et `ANDROID_HOME` défini
(ou un fichier `local.properties` contenant `sdk.dir=/chemin/vers/Android/Sdk`).

```bash
./gradlew assembleDebug
# APK : app/build/outputs/apk/debug/app-debug.apk
```

## Compiler l'APK dans le cloud (GitHub Actions)

Sans SDK Android sur votre PC : sur GitHub, onglet **Actions** → « Compiler l'APK » → **Run workflow** (ou simplement un push
sur une branche `claude/…`). Le workflow lance les tests JVM, télécharge le modèle, compile et publie l'artefact
**PostFocus-debug-apk** (zip contenant `app-debug.apk`, à décompresser puis installer). En cas d'échec, les journaux
montrent l'erreur de compilation et l'artefact `rapports-echec` contient les rapports.

## Installation sur le téléphone

1. Sur le Xiaomi 14T : Paramètres → À propos du téléphone → toucher 7 fois « Version de MIUI/HyperOS »,
   puis Paramètres supplémentaires → Options pour les développeurs → activer « Débogage USB »
   (et « Installer via USB » si proposé).
2. Brancher le téléphone, accepter l'empreinte RSA, puis : `adb install -r app/build/outputs/apk/debug/app-debug.apk`
   (ou `./gradlew installDebug`). Sans `adb` : copier l'APK sur le téléphone et l'ouvrir
   (autoriser l'installation depuis le gestionnaire de fichiers utilisé).

## Tests unitaires JVM (sans SDK Android)

Tous les calculs (flou, profondeur, guidage, macro, sélection d'objectifs…) vivent dans le module `:core`,
du Kotlin pur testable sur n'importe quel PC :

```bash
./gradlew -PcoreOnly :core:test     # sans SDK Android
./gradlew :core:test                # avec le SDK, même résultat
```

## Rendu du flou (étape 4)

- **OpenGL ES 3.0 hors écran** (EGL + shader GLSL `app/src/main/assets/shaders/blur.frag`), pas RenderScript.
  AGSL n'a pas été retenu car il exige Android 13 (API 33) alors que `minSdk` = 29 ; OpenGL ES fonctionne partout.
- Modèle physique : le rayon du disque de flou est proportionnel à l'écart de *profondeur inverse* avec le plan net
  et inversement proportionnel au nombre d'ouverture (f/1,4 = flou maximal, f/16 ≈ presque net).
  Le rayon est une fraction du grand côté de l'image : l'aperçu (1280 px) et l'export donnent le même rendu.
- **Anti-halo** : (1) la profondeur est affinée par un **filtre guidé** par la luminance de la photo (le contour du sujet
  suit le vrai contour) ; (2) chaque échantillon du disque ne compte que s'il « couvre » le pixel (un sujet net ne
  déborde jamais sur le fond flou) ; (3) lectures sans interpolation près des contours.
- L'export est rendu **par bandes** (pas de blocage du GPU) en pleine résolution, jusqu'à 16 Mpx (un JPEG de 12 Mpx
  passe intégralement) ; au-delà la taille est réduite et l'application l'indique.
- `core/.../blur/DiskBlurReference.kt` est la **référence CPU** du shader (mêmes formules) : c'est elle qui est testée
  sur JVM. `tools/shader-check/test.js` (facultatif, nécessite Node + Playwright) vérifie le vrai shader dans WebGL2.

## Mode macro (étape 5)

- **Rafale** : mise au point manuelle via l'interop Camera2 (`CONTROL_AF_MODE_OFF` + `LENS_FOCUS_DISTANCE`, en dioptries,
  de la distance minimale de l'objectif jusqu'à l'infini ; 8 à 30 images, plage réglable). Exposition et balance des blancs
  sont verrouillées. Avant chaque image l'application attend, via les résultats d'aperçu (`LENS_STATE`,
  `LENS_FOCUS_DISTANCE`), que l'objectif soit immobile à la bonne distance ; sinon elle se contente d'un délai fixe et le dit.
- Seuls les objectifs qui exposent une vraie mise au point manuelle sont proposés ; sinon un message clair explique le repli
  (photo normale + profondeur estimée par le modèle).
- **Alignement** (le grossissement varie avec la mise au point) : OpenCV `findTransformECC` affine, en 2 niveaux de pyramide,
  entre images voisines, chaînées vers l'image centrale. Une transformation implausible (échelle hors 0,9–1,12, décalage > 12 %)
  est rejetée et remplacée par l'identité ; le nombre d'échecs est affiché.
- **Netteté** : |Laplacien| lissé par image ; **profondeur réelle** = image de netteté maximale par pixel (interpolation
  parabolique), pixels peu fiables remplis par filtre guidé pondéré, contours calés sur l'image.
- **Deux sorties** : « Enregistrer l'empilement » (moyenne pondérée des images alignées, nette partout) et « Flou réglable »
  (l'image empilée + sa vraie carte de profondeur ouvrent l'éditeur de l'étape 4).
- Mémoire : standard ≈ 8 Mpx, « haute définition » ≈ 24 Mpx (plus lent, plus gourmand ; message clair en cas de manque de mémoire).
- OpenCV Android (`org.opencv:opencv`, Maven Central) est la seule bibliothèque ajoutée pour cette étape.
  Les images de la rafale sont temporaires (cache de l'appli) et supprimées après traitement.

## DNG + JPEG (étape 6, optionnel)

- Un bouton « JPEG / DNG + JPEG » apparaît dans l'écran de capture **uniquement** si CameraX annonce que l'objectif courant sait
  enregistrer RAW + JPEG (`ImageCapture.getImageCaptureCapabilities(...)` de CameraX 1.5). Sinon : rien n'est affiché, JPEG seul.
- Le `.dng` et le `.jpg` portent le même nom (`PF_…`) dans `Pictures/PostFocus`. La carte de profondeur est calculée sur le JPEG.
- ⚠ Cette API n'a pas pu être compilée ni testée avant livraison : tout est dans `camera/RawCapture.kt`, appelé par **réflexion**.
  Si un nom ou une signature diffère, la fonction se déclare indisponible et le reste de l'application n'est pas affecté.
  Les appareils Xiaomi ne proposent souvent le RAW qu'à certaines caméras (voir le diagnostic de l'étape 1).

## Limites connues

- L'application n'a **jamais été compilée avec le SDK Android** par son auteur (SDK inaccessible depuis l'environnement de
  développement) : elle a été vérifiée avec un banc de compilation approchant (Android 16, ONNX Runtime et OpenCV réels,
  CameraX / AndroidX simulés d'après leur API) et 63 tests JVM sur `:core`. Une erreur de compilation ou d'exécution sur le
  téléphone est possible : copier le message, il sera corrigé.
- Le modèle de profondeur n'est pas dans le dépôt (téléchargement : `scripts/fetch_model.sh`, voir plus haut).
- Rendu GPU vérifié dans WebGL2 (même shader), pas sur un GPU Adreno ; ONNX Runtime et OpenCV non exécutés sur appareil.

## Architecture

- `:core` — algorithmes purs, sans dépendance Android (testés sur JVM).
- `:app` — interface Compose, ViewModel + repository, CameraX/Camera2, rendu OpenGL ES, ONNX Runtime, OpenCV.

## Vérifications manuelles — Étape 1 : diagnostic caméra

1. Accueil → « Diagnostic caméra » s'ouvre **sans** demander de permission.
2. Une carte par caméra visible (au moins les caméras 0 et 1) ; la caméra arrière logique indique ses caméras physiques.
3. Pour chaque caméra : focale, distance minimale de mise au point (en cm), « Mise au point manuelle », RAW, profondeur native.
4. « Copier » met le texte dans le presse-papiers (le coller dans une note pour vérifier) ; « Partager » ouvre la feuille de partage.
5. Garder ce texte : il dit ce que le téléphone permet réellement (notamment si les objectifs ultra grand-angle et
   téléobjectif sont visibles comme caméras séparées ou seulement via le zoom de la caméra logique).

## Vérifications manuelles — Étape 2 : capture

1. Accueil → « Prendre une photo » : Android demande la permission **Caméra** (la seule). Refuser une fois puis
   « Autoriser la caméra » ; refuser définitivement doit proposer « Ouvrir les réglages ».
2. L'aperçu s'affiche en 4:3 (bandes noires possibles : on voit tout le cadre, rien n'est rogné).
3. Sous l'aperçu, des pastilles d'objectif (« Ultra grand-angle · 15 mm », « Principal · 24 mm »,
   « Téléobjectif · 50 mm ») : comparer avec le diagnostic. Chaque pastille doit changer le cadrage ;
   si un objectif ne s'ouvre pas, un message s'affiche et l'application ne plante pas.
4. Toucher l'aperçu : anneau blanc, puis vert (mise au point réussie) ou rouge (échec).
5. Déclencheur : message « Photo enregistrée dans Pictures/PostFocus ». Ouvrir la Galerie / Google Photos :
   album **PostFocus**, photo dans le bon sens, en portrait **et** en tenant le téléphone en paysage.
6. La miniature en bas à gauche apparaît après la capture (elle ouvrira l'éditeur à l'étape 4).

## Vérifications manuelles — Étape 3 : carte de profondeur

Avec le modèle placé dans `assets/models/` (voir ci-dessus) :

1. Prendre une photo : sous l'aperçu, le texte passe par « Profondeur : Lecture… / Estimation… / Affinage… » puis
   « Profondeur prête ✓ ». Le calcul ne bloque pas la prise de vue suivante (ordre de grandeur : 1 à 5 s).
2. Vérifier les fichiers (APK de débogage) :
   `adb shell run-as app.postfocus ls -l files/depth` → pour chaque photo, `PF_….depth` (≈ 3,5 Mo) et `PF_….json`.
   `adb shell run-as app.postfocus cat files/depth/PF_….json` doit montrer `depthSource: "depth-anything-v2-small"`.
3. Sans le modèle : la photo est quand même enregistrée, et le message « Modèle de profondeur absent… » s'affiche.
4. Si le modèle est présent mais que le calcul échoue, le message d'erreur est affiché (le copier pour le rapporter).

## Vérifications manuelles — Étape 4 : éditeur de flou

1. Accueil → « Retoucher le flou d'une photo » → la liste affiche les photos déjà traitées ; ou toucher la miniature
   dans l'écran de capture ; ou « Importer une photo de la galerie » (elle est **copiée** dans Pictures/PostFocus,
   l'originale n'est pas touchée).
2. L'éditeur affiche un aperçu ; **toucher le sujet** : il devient net (anneau blanc + point bleu) et le fond se floute.
   Toucher le fond : c'est le sujet qui se floute. Toucher plusieurs endroits à différentes distances.
3. Le curseur « Ouverture » (f/1,4 → f/16) suit le doigt de façon fluide (aperçu 1280 px). À f/16 presque tout est net.
4. **Contours** : zoomer mentalement sur le bord du sujet (cheveux, épaules) : pas de liseré clair/sombre,
   transition douce. Si un défaut apparaît, noter l'ouverture et décrire la scène.
5. « Maintenir : original » affiche la photo non floutée tant qu'on appuie. Le commutateur « Profondeur » montre la carte
   (blanc = proche, noir = loin, rouge = plan net) : le sujet doit être clair, le fond sombre.
   **Si c'est l'inverse**, toucher « Inverser la profondeur » (le résultat est mémorisé) et me le signaler.
6. « Enregistrer (pleine résolution) » : barre de progression puis « Enregistrée dans Pictures/PostFocus (4000×3000) ».
   Dans la galerie : un NOUVEAU fichier `PF_…_flou_f2-8.jpg` ; l'original est inchangé. Noter la durée.
7. Quitter puis rouvrir la photo : le point net et l'ouverture sont retrouvés (réglages dans `files/depth/<nom>.json`).
8. Sans modèle de profondeur : l'éditeur propose le repli « sol » (bas = proche) et l'indique clairement.

## Vérifications manuelles — Étape 5 : mode macro

Préparer : sujet immobile très proche (pièce de monnaie, fleur, circuit imprimé), téléphone sur un support si possible.

1. Accueil → « Mode macro ». Les puces d'objectifs ne montrent que ceux dont la mise au point manuelle est possible, avec
   leur distance minimale (« dès 10 cm »). Noter lesquels apparaissent (comparer au diagnostic de l'étape 1) ; si aucun :
   le message d'indisponibilité doit s'afficher avec le bouton Retour.
2. Par défaut l'objectif qui focalise le plus près est choisi (souvent l'ultra grand-angle). Régler 15 images, plage
   par défaut, puis « Lancer la rafale macro ». Observer sur l'aperçu que la mise au point **balaie du proche vers le loin**
   (flou/net qui se déplace). Noter la durée de la rafale.
3. Le message final indique « N/N images avec mise au point confirmée » : si N est bien plus petit que le total, l'appareil
   ne publie probablement pas `LENS_STATE`/`LENS_FOCUS_DISTANCE` comme prévu : me le signaler.
4. Après le traitement (étapes « Alignement », « Cartes de netteté », « Empilement »), l'image empilée s'affiche : elle doit
   être nette sur toute la profondeur du sujet. « Voir la profondeur » : blanc = proche, noir = loin ; le relief du sujet doit
   y être lisible. Si c'est inversé ou très bruité, me le signaler avec la scène.
5. Vérifier l'absence de doubles contours / franges sur les bords (défaut d'alignement) ; refaire avec un support si présent.
   Le message indique le nombre d'alignements impossibles (idéalement 0).
6. « Enregistrer l'empilement » : un nouveau `PF_…_macro.jpg` apparaît dans Pictures/PostFocus.
7. « Flou réglable (éditeur) » : l'éditeur s'ouvre sur l'image empilée avec la **vraie** profondeur (pas d'estimation par le
   modèle) : toucher le sujet, régler l'ouverture, exporter.
8. Essayer 8 puis 30 images, une plage réduite, et « haute définition » : noter durées et éventuels messages de mémoire.
9. Quitter l'écran pendant la rafale : l'autofocus doit revenir normalement dans l'appli Appareil photo Xiaomi.

## Vérifications manuelles — Étape 6 : DNG optionnel

1. Écran de capture : la pastille « JPEG » (en haut) est-elle visible ? Si **non** pour tous les objectifs : l'appareil / CameraX
   n'annonce pas RAW + JPEG ; c'est normal (comparer avec « RAW » dans le diagnostic). Le reste doit fonctionner comme avant.
2. Si elle est visible : la toucher → « DNG + JPEG » ; l'aperçu se relie brièvement. Si le message « DNG indisponible avec cette
   version de CameraX » apparaît, l'API par réflexion ne correspond pas : me le signaler (JPEG seul reste utilisable).
3. Prendre une photo : dans la galerie / gestionnaire de fichiers, `Pictures/PostFocus/PF_….dng` **et** `PF_….jpg` doivent exister
   avec le même nom. Vérifier que le `.dng` s'ouvre dans une visionneuse DNG (Lightroom, Snapseed…) et fait plusieurs Mo
   (un `.dng` de quelques centaines d'octets ou un fichier mal étiqueté signale une inversion RAW/JPEG : me le dire).
4. La miniature et la profondeur se calculent sur le JPEG ; changer d'objectif repasse en JPEG si le nouvel objectif n'a pas de RAW.

## Xiaomi 14T (2406APNFAG, Android 16) — ce que le diagnostic réel montre

- Une seule caméra arrière visible : la **logique 0** (zoom ×0,6 à ×10) regroupant l'**ultra grand-angle** (physique 3, 15 mm éq.,
  mise au point **fixe**) et le **principal** (physique 6, 23 mm éq., f/1,7, mise au point manuelle, **10 cm minimum**).
  Le téléobjectif n'est pas exposé aux applications tierces : ×2 à ×10 est du zoom numérique de la caméra logique.
- **Macro** : seul l'objectif principal est proposé (balayage de 10 cm à l'infini). On ne peut pas s'approcher à moins de 10 cm :
  l'ultra grand-angle « macro » de Xiaomi n'a pas de mise au point réglable.
- Les distances de mise au point sont « non étalonnées » : les valeurs en cm affichées sont approximatives ; la profondeur
  calculée est correcte en relatif (ce dont l'éditeur a besoin).
- RAW (DNG) est annoncé sur la caméra logique et les deux physiques.
