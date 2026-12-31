# Q25 Xposed Modules

Xposed modules that make apps fit the 720x720 screen of the BlackBerry / Zinwa Q25. The apps themselves are not modified.

> [!NOTE]
> These modules are meant for Android 14 (stock ROM / benOS). They have not been tested on Android 16 or 17 (LineageOS).

## Instagram

Uses Instagram's tablet layout.

| Before | After |
|---|---|
| <img src="docs/instagram-before.png" width="360"> | <img src="docs/instagram-after.png" width="360"> |

## YouTube

Videos no longer get stuck in fullscreen.

| Before | After |
|---|---|
| <img src="docs/youtube-before.png" width="360"> | <img src="docs/youtube-after.png" width="360"> |

## Calendar

Brings back Google Calendar's toolbar, menu and view switch.

| Before | After |
|---|---|
| <img src="docs/calendar-before.png" width="360"> | <img src="docs/calendar-after.png" width="360"> |

## Smart Launcher

For Smart Launcher 6. App pages start at the top of the screen, and home screen labels are as wide as those on the app page, so they wrap less often. On the app page, a word that is slightly too long is drawn narrower instead of being broken.

| | Before | After |
|---|---|---|
| App page | <img src="docs/smart-launcher-app-page-before.png" width="320"> | <img src="docs/smart-launcher-app-page-after.png" width="320"> |
| Labels | <img src="docs/smart-launcher-labels-before.png" width="320"> | <img src="docs/smart-launcher-labels-after.png" width="320"> |

To turn the first one off: **Settings > App page > Advanced settings > [xposed] Stack apps from top**.

It also fixes **Grid properties** for the home screen and the app page. On a square screen, Columns and Use custom padding did nothing on the app page, and Columns and Rows were swapped on the home screen.

It also prevents one crash of the app page, "Called attach on a child which is not detached", which probably comes from making folders.

If Smart Launcher crashes twice within 10 minutes, the module stays off the next time it starts, until 10 minutes after the last crash.

## Settings

Removes the empty space, shows the account photo, and gives the keyboard settings clearer names that search can find.

| | Before | After |
|---|---|---|
| Home | <img src="docs/settings-home-before.png" width="320"> | <img src="docs/settings-home-after.png" width="320"> |
| Search | <img src="docs/settings-search-before.png" width="320"> | <img src="docs/settings-search-after.png" width="320"> |
| Pages | <img src="docs/settings-page-before.png" width="320"> | <img src="docs/settings-page-after.png" width="320"> |

## Volume

Media volume in steps of 5% instead of about 7%, with the percentage above the slider in the system's own volume panel.

It also evens out low volume on Bluetooth. Android turns its own signal down at volume steps 1 to 3 and stops at step 4, so going from 20% to 27% was a jump of 6 dB on top of the headset's own step. Now it is 3 dB per 5%, up to 30%.

On the phone's speaker and wired headphones the phone's volume table still has 15 levels, so five steps sound the same as the one before: 20%, 40%, 60%, 80% and 100%.

Android and its Bluetooth app still save the volume in the stock 15 steps, and the module only remembers how far it is towards the next one. So it can be turned off or uninstalled at any time, without changing the volume first: after a restart each volume is at the stock step below, at most 5 points lower. 5% becomes 7% instead of silence. Other apps see the stock steps.

Turn off **Fine Volume Steps** in Q25 Toolbox: it catches the volume keys first. Restart the phone after turning the module on or off.

## Lockscreen media player fix

The media player's play button no longer overlaps the name of the audio output, such as "AirPods Pro". The button sits 12dp lower; the player keeps its size. Works on the lock screen and in the notification shade.

In the notification shade, the player shows only after you expand quick settings (pull down a second time), which leaves more room for notifications. The lock screen still shows it, until you pull down the shade there.

Scope: System UI. Restart the phone after turning the module on or off.

## GPU mode

Part of the Settings module: **Q25 Hardware Settings > GPU mode**, and a quick settings tile. For games that lag while the GPU looks half idle.

| Settings | Quick settings tile |
|---|---|
| <img src="docs/gpu-mode-settings.png" width="360"> | <img src="docs/gpu-mode-tile.png" width="360"> |

| Mode | Lowest GPU clock | Urban Reign, mission 99 (ARMSX2) |
|---|---|---|
| Default | 390 MHz | about 50 fps |
| Performance | 767 MHz | about 60 fps |

Performance applies to every app and uses more battery. The kernel's heat and battery limits still come first.

It needs root: in KernelSU, allow superuser for **Q25 Settings**. Nothing else to install.

Before you turn the module off, choose Default: the app keeps setting the last mode at every start.
