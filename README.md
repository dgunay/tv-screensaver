# Android TV Screensaver

![Demo: a track change, the clock changing minute, a motion photo, then vertical photos](docs/demo.webp)

*Rendered on a computer with the app's drawing code. The music and weather are sample data.*

This is a screensaver for Android TV that is made to be incredibly specific to
what I want.  

Motivations:

- The stock screensaver had a feature where you could put any Google Photos
  album you wanted as a screensaver, but Google removed it.
- In 2026, if you have an open platform and the magical power of Giving a Shit,
  you don't need to put up with bad software.

The overall design is inspired by [Material 3 Expressive guidelines](https://m3.material.io/blog/building-with-m3-expressive)

Features:

- Provide photos for it to pull from
- Transitions with motion photo support
- Animated Now Playing widget with cover art and song transitions
- Animated clock
- Clock and widget placement:
  - automatically tries to avoid interesting parts of your photos
  - Clock color is adjusted based on the photo shown
  - Burn-in avoidance

- Captions based on date/time/place from EXIF data
- Weather in both Fahrenheit and Celsius, with high/low temps and rain/storm
  forecasts
- Vertical photos are in cards rather than being cropped

## Requirements

Tested only on a Hisense TV running Android TV 10 (1920x1080 interface), with a
Linux desktop. Android 10 is the minimum. Other TVs and newer Android versions are
untested.

- Linux with `podman`, `git` and `adb`. The Android SDK is installed in a
  container. The first build downloads a few GB.
- For photos: Python 3, ImageMagick 7 (the `magick` command), `ffmpeg`, and
  Ghostscript or colord for an sRGB colour profile. HEIC photos require
  ImageMagick with HEIC support.
- Optional: [Tailscale](https://tailscale.com) on the computer and a phone, for
  sending photos from the phone.

## Setup

1. **Enable network debugging on the TV.** In Settings > Device Preferences >
   About, press OK on "Build" seven times. Then enable USB debugging (or network
   debugging, if listed) under Developer options. While this is on, any device on
   the network can request a connection. Accept only known computers.

2. **Create the settings file,** then set the TV's address and the weather
   location in it.

   ```sh
   cp local.properties.example local.properties
   ```

3. **Connect to the TV** and accept the prompt on its screen. Replace the address
   with the TV's.

   ```sh
   adb connect 192.168.1.50:5555
   export ANDROID_SERIAL=192.168.1.50:5555
   ```

4. **Build and install.** The command refuses to install while media is playing on
   the TV.

   ```sh
   .dev/droid tv-install
   ```

5. **Set it as the screensaver.** The first command prints the current
   screensaver, which is needed to switch back later.

   ```sh
   adb shell settings get secure screensaver_components
   adb shell settings put secure screensaver_components dev.devin.tvscreensaver/dev.devin.tvscreensaver.Screensaver
   adb shell settings put secure screensaver_enabled 1
   ```

6. **Allow Now Playing** (optional). Android requires notification access to read
   what is playing. The app does not read notifications.

   ```sh
   adb shell cmd notification allow_listener dev.devin.tvscreensaver/dev.devin.tvscreensaver.NowPlayingAccess
   ```

7. **Start the screensaver** without waiting for the TV to go idle:

   ```sh
   adb shell am start -n com.android.systemui/.Somnambulator
   ```

Until photos are added, only the clock, weather and Now Playing are shown.

### Notes

- The first build creates a signing key in `.android/`. Android rejects updates
  signed with a different key, so losing it means uninstalling before the next
  install.
- Now Playing covers media playing on the TV itself, not on other devices. Only
  Spotify has been tested.
- The clock follows the TV's 12 or 24-hour setting. Captions are in English with
  12-hour times.
- The app's name is set in `app/src/main/res/values/strings.xml`.

### Uninstalling

Restore the previous screensaver with the `settings put` command from step 5, then
uninstall the app. This also deletes its photos from the TV.

```sh
adb uninstall dev.devin.tvscreensaver
```

## Providing photos

Photos are kept in `photos/` in this repo's folder on the computer (gitignored).
A service, [`.dev/tv-photos`](.dev/tv-photos), resizes them for the TV and copies
them over adb.

After installing the app, run the service once. This also creates `photos/`.

```sh
.dev/tv-photos --once
```

To run it in the background, from the repo's folder:

```sh
mkdir -p ~/.config/systemd/user
sed "s|REPO|$PWD|" .dev/tv-photos.service > ~/.config/systemd/user/tv-photos.service
systemctl --user daemon-reload
systemctl --user enable --now tv-photos
journalctl --user -u tv-photos    # view the log
```

There are two ways to add photos:

- **From a phone:** share them to the computer with Tailscale. The service takes
  **every** image from Tailscale's inbox and leaves other files there. It needs
  permission: `sudo tailscale set --operator=$USER`. Sharing from Google Photos
  can strip the location, in which case captions show only the date and time.
- **From the computer:** put image files in `photos/`, or a zip downloaded from
  [photos.google.com](https://photos.google.com). Zips are unpacked and duplicates
  skipped. The original zips are kept in `photos/.unpacked/` and can be deleted.
  These downloads keep their location.

Deleting a photo from `photos/` also removes it from the TV.

There is no limit on the number of photos other than the TV's free space. A still
takes roughly 0.4 MB on the TV, and a motion photo roughly 2.3 MB.

## Privacy

- **Photos** are copied from the computer to the TV over the local network. The
  TV's copies have their metadata removed, but captions, including places, are
  stored beside them.
- **Place names** are looked up on the computer, in a list downloaded from GeoNames
  the first time a photo has a location.
- **Weather** requests send the location to Open-Meteo, rounded to about 10 km. The
  exact coordinates from `local.properties` are built into the APK.

## Development

```sh
.dev/droid test     # unit tests
.dev/droid shots    # render the screensaver to app/screenshots/, no TV needed
```

## Credits

- Weather: [Open-Meteo](https://open-meteo.com) (CC BY 4.0). Its free service is
  for non-commercial use.
- Place names: [GeoNames](https://www.geonames.org) (CC BY 4.0)
- Fonts: Google Sans Flex and Manrope, SIL Open Font License (see
  [`licenses/`](licenses))
- Sample paintings: public domain, from the
  [Art Institute of Chicago](https://www.artic.edu)

## License

[MIT](LICENSE)
