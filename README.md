# Namaz Vakti pour Android

Le site https://namaz-vakti.kilinc.fr (dépôt `namaz-vakti-frontend`) en plein écran, avec sa connexion (compte, Raspis, accès), six widgets (moyen, moyen avec l'heure, petit, et trois sur une ligne) et une notification avec compte à rebours. Android 8 ou plus récent. Rien ne passe par le Play Store.

## Fonctionnement

- **Site** : affiché par l'appli elle-même (`WebView`, `StartActivity.kt`). Les liens extérieurs s'ouvrent dans le navigateur. Le site reconnaît l'appli à « NamazVaktiApp » dans l'agent utilisateur ; dans son menu, « Widgets » (`/appli`) ouvre les réglages.
- **Horaires** : `GET /api/times/<id>` du site, une fois par jour. Environ une semaine est gardée sur le téléphone.
- **Compte à rebours** : `Chronometer` d'Android, qui avance chaque seconde sans réveiller l'appli. Une alarme exacte change la couleur à 45 et 10 min, puis l'horaire visé. Le contour avance toutes les 5 min, seulement si le téléphone est déjà réveillé (`Refresh.kt`).
- **Règles et couleurs** : les mêmes que `public/static/hero.js` et `style.css` du site (`Times.kt`, `Sky.kt`). Si elles changent là-bas, change-les ici.
- **Aspect** : ciel, clair ou sombre, opacité du fond, et taille de chaque élément par widget (« Widgets » dans le menu, puis « Personnaliser » : `LookActivity`, `Look`, `Part`).
- **Ville** : celle de l'appli, ou celle choisie en posant un widget.
- **Notification** : désactivée au départ, se règle dans « Widgets » (menu du site, ou appui long sur l'icône). Balayée, elle revient à l'horaire suivant.
- **Langues** : celles du site, d'après la langue du téléphone (`res/values-*`).
- **Mise à jour** : l'appli lit `version.json` dans la dernière Release une fois par jour, prévient, télécharge et installe. À la première fois, Android demande d'autoriser Namaz Vakti à installer des applis.

## Publier une version

`.github/workflows/android.yml` teste l'appli à chaque changement. Une fois le changement dans `main`, il publie une Release avec `namaz-vakti.apk`, signé. Adresse fixe : `https://github.com/isko7/namaz-vakti-android/releases/latest/download/namaz-vakti.apk`.

La signature demande deux secrets GitHub, `ANDROID_KEYSTORE` et `ANDROID_KEYSTORE_PASSWORD`. Le script `outils/creer-cle.sh` crée la clé sur Mac et les copie un par un. Sans eux, rien n'est publié.

**Garde la clé** : une version signée avec une autre clé ne peut pas remplacer l'appli installée. Son empreinte est aussi dans le `/.well-known/assetlinks.json` du site ; sans elle, les liens du site s'ouvrent dans le navigateur au lieu de l'appli.

L'appli cherche toujours la Release la plus récente.

## Développement

```bash
export ANDROID_HOME=/chemin/vers/android-sdk   # platforms;android-36, build-tools;36.0.0
./gradlew testDebugUnitTest lintRelease assembleRelease
```

Les tests dessinent les vrais widgets, dans plusieurs langues et tailles : images dans `app/build/rendu`.
