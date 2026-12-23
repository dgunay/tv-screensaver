# Android TV Screensaver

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

## Before you start

I built this for one TV and one Linux desktop, and those are all it's been tested
on: a Hisense running Android TV 10, with a 1920x1080 interface. It needs Android
10 or newer. Other TVs, and newer Android versions especially, may behave
differently.

You need:

- a Linux computer with `podman`, `git` and `adb`. The Android tools live in a
  container, so there's no SDK to install. The first build downloads a few GB.
- for photos: Python 3, ImageMagick 7 (the `magick` command), `ffmpeg`, and
  Ghostscript or colord for their sRGB colour profile. HEIC photos need an
  ImageMagick built with HEIC support.
- optionally, [Tailscale](https://tailscale.com) on the computer and your phone,
  to send photos from the phone

## Setup

1. **Turn on network debugging on the TV.** In Settings > Device Preferences >
   About, press OK on "Build" seven times. Then turn on USB debugging (or network
   debugging, if your TV lists it) under Developer options. Anyone on your network
   can then ask to connect, so only accept computers you know.

2. **Fill in your settings:** the TV's IP address, and where you want the weather
   for.

   ```sh
   cp local.properties.example local.properties
   ```

3. **Connect, and accept the prompt on the TV.** Use your TV's address here and
   below.

   ```sh
   adb connect 192.168.1.50:5555
   export ANDROID_SERIAL=192.168.1.50:5555
   ```

4. **Build and install.** This refuses while something is playing on the TV.

   ```sh
   .dev/droid tv-install
   ```

5. **Make it the screensaver.** The first command prints the current one: keep
   that, in case you want to go back.

   ```sh
   adb shell settings get secure screensaver_components
   adb shell settings put secure screensaver_components dev.devin.tvscreensaver/dev.devin.tvscreensaver.Screensaver
   adb shell settings put secure screensaver_enabled 1
   ```

6. **Allow Now Playing** (optional). Android only lets an app see what's playing
   if it has notification access. The app doesn't read your notifications.

   ```sh
   adb shell cmd notification allow_listener dev.devin.tvscreensaver/dev.devin.tvscreensaver.NowPlayingAccess
   ```

7. **Try it** without waiting for the TV to go idle:

   ```sh
   adb shell am start -n com.android.systemui/.Somnambulator
   ```

It shows just the clock and weather until you add photos.

Good to know:

- The first build creates a signing key in `.android/`. Keep it: Android refuses
  updates signed with a different one, so you'd have to uninstall first.
- Now Playing only sees music playing on the TV itself. I've only tested Spotify.
- The clock follows the TV's 12 or 24-hour setting. Captions are always in English
  with 12-hour times.
- The app is called "Devin's Screensaver". Change that in
  `app/src/main/res/values/strings.xml`.

To undo it all, put the old screensaver back with the `settings put` command from
step 5, then run `adb uninstall dev.devin.tvscreensaver`. That also deletes its
photos from the TV.

## Providing photos

Photos live in `photos/` in this repo's folder on your computer (gitignored). A
small service there, [`.dev/tv-photos`](.dev/tv-photos), prepares them for the
TV's screen and copies them over adb.

Install the app first. Then try the service once, which also creates `photos/`:

```sh
.dev/tv-photos --once
```

To keep it running in the background:

```sh
mkdir -p ~/.config/systemd/user
sed "s|REPO|$PWD|" .dev/tv-photos.service > ~/.config/systemd/user/tv-photos.service
systemctl --user daemon-reload
systemctl --user enable --now tv-photos
journalctl --user -u tv-photos    # what it's been doing
```

There are two ways to add photos:

- **From a phone:** share them to the computer with Tailscale. The service takes
  **every** image from Tailscale's inbox and leaves other files alone. It needs
  permission first: `sudo tailscale set --operator=$USER`. Sharing from Google
  Photos strips the location, so those captions only have the date and time.
- **From the computer:** put image files in `photos/`, or a zip downloaded from
  [photos.google.com](https://photos.google.com). Zips are unpacked, repeats are
  skipped, and these downloads keep their location.

To remove a photo, delete it from `photos/` and it disappears from the TV too.

## Privacy

- **Photos** go from your phone to your computer to the TV, and nowhere else. The
  TV's copies have their metadata removed, but captions are stored beside them.
- **Places** are looked up on your computer, in a list downloaded from GeoNames
  the first time a photo has a location.
- **Weather** sends your location to Open-Meteo, rounded to about 10 km. The
  coordinates you enter are built into the app as they are, so don't share your
  APK.

## Development

```sh
.dev/droid test     # unit tests
.dev/droid shots    # renders the screensaver to app/screenshots/, no TV needed
```

## Credits

- Weather by [Open-Meteo](https://open-meteo.com) (CC BY 4.0). Its free service is
  for non-commercial use.
- Place names from [GeoNames](https://www.geonames.org) (CC BY 4.0)
- Fonts: Google Sans Flex and Manrope, under the SIL Open Font License (see
  [`licenses/`](licenses))
- Sample paintings: public domain, from the
  [Art Institute of Chicago](https://www.artic.edu)

The code is under the [MIT license](LICENSE).
