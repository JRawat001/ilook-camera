# iLook Camera

A camera app for your Samsung Galaxy S23 FE that gives photos an iPhone-style look, with special care for skin tones.

**Styles:** Vivid (default), Natural, Bright, Warm, Original (no processing, for comparing).
**Controls:** shutter, front/back flip, flash (off/auto/on), pinch to zoom, tap to focus.
Photos are saved to **Pictures/iLook** (they show up in your Gallery).

## How to get the app on your phone (no Android Studio needed)

GitHub will build the app for you, free, in the cloud.

1. **Make a GitHub account** at github.com (free).
2. Tap **+** (top right) > **New repository**. Name it `ilook-camera`, choose **Public**, tap **Create repository**.
3. On the new repo page tap **uploading an existing file**. On your computer, open this unzipped folder and drag **everything inside it** into the page (all files and folders).
   - Make sure the `.github` folder goes up too. It is a "hidden-style" folder name, so on a Mac press Cmd+Shift+. to see it.
   - If it didn't upload: tap **Add file > Create new file**, type `.github/workflows/build.yml` as the name, paste the contents of that file, and commit.
4. Scroll down and tap **Commit changes**.
5. Open the **Actions** tab. A run called "Build iLook Camera APK" starts by itself and takes about 3-5 minutes. Wait for the green tick.
6. On your phone, open `https://github.com/YOUR-USERNAME/ilook-camera/releases/latest` and tap **iLook.apk** to download it.
7. Open the downloaded file and tap **Install**.
   - If it says installs from this source aren't allowed, tap **Settings** and turn on **Allow from this source**.
   - If Google Play Protect warns you, tap **More details > Install anyway**. This warning appears for every app that is not from the Play Store.
8. Open **iLook Camera** and allow the camera.

**If the build fails (red cross in Actions):** tap the failed run, copy the red error text, and send it to me. I will fix it.

## Changing the look yourself

All the style settings are in `app/src/main/java/com/ilook/camera/Style.java`. Each look is one line of numbers, and the top of the file explains what each number does.

On GitHub: open that file > tap the pencil icon > change a number > **Commit changes**. GitHub rebuilds the app, and you install the new `iLook.apk` the same way (it installs over the old one, your settings stay).

## Good to know

- The live preview shows an approximate version of the look. The **saved photo gets the full treatment**, including the skin-tone processing, so it looks better than the preview.
- After you press the shutter, the photo takes about 1-3 seconds to process and save.
- Skin is found by colour, so a very orange or red object can be nudged a little too.
- Photos are about 12 megapixels. There is no video, night mode or portrait blur in this version.
- The app is signed with a personal key stored in this project. That is fine for your own phone.
