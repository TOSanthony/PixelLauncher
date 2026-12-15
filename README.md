# Pixel Launcher (clone)

Lanceur Android inspiré du Pixel Launcher : date en haut, icônes d'accueil, dock de 4 applis,
barre de recherche en bas, tiroir d'applications (balayage vers le haut), notifications (balayage vers le bas).
Balayage vers la droite sur l'accueil : page « Actualités » (flux RSS franceinfo, Le Monde, Numerama, Frandroid ; modifiables dans `FEEDS`).
Appui long sur une icône : ajouter/retirer de l'accueil ou du dock, infos, désinstaller.

## Obtenir l'APK
1. Crée un dépôt GitHub et pousse ce dossier (branche `main`).
2. Onglet **Actions** → « Build APK » (se lance au push, ou « Run workflow »).
3. Télécharge l'artefact `PixelLauncher-apk`, dézippe, installe `app-debug.apk`.
4. Réglages Android → Applis par défaut → Appli d'accueil → Pixel Launcher.

Build local : `gradle assembleDebug` (JDK 17, Android SDK 34, Gradle 8.9+).
