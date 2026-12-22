# Third-Party Licenses

This project bundles or adapts code from the following third-party
software. Copyright notices, license texts, and references to the
bundled license files are provided below.

## Bundled libraries

- **Arboard Java 1.1.2** (`io.github.imurx:arboard:1.1.2`), by ImUrX:
  <https://github.com/ImUrX/arboard-java>. The Apache-2.0 and MIT license
  texts are included in `META-INF/licenses/arboard/LICENSE-APACHE` and
  `META-INF/licenses/arboard/LICENSE-MIT`.
- **Native Utils 1.0.0** (`com.github.ramanrajarathinam:native-utils:1.0.0`):
  <https://github.com/raman-r-4978/native-utils>. The MIT license and
  copyright notice are included in `META-INF/licenses/native-utils/LICENSE`.
- **JNA and JNA Platform 5.17.0**, by Timothy Wall and contributors:
  <https://github.com/java-native-access/jna/tree/5.17.0>. JNA is
  dual-licensed under LGPL-2.1-or-later or Apache-2.0; the upstream
  licensing notice and both texts are included in
  `META-INF/licenses/jna/LICENSE`, `META-INF/licenses/jna/AL2.0`, and
  `META-INF/licenses/jna/LGPL2.1`. Java classes are retained; only the
  unused native binaries for the explicitly excluded operating-system
  and architecture targets are omitted from this distribution.

---

## Screencopy (ImUrX/screencopy)

The screenshot-to-clipboard feature inside
`vorga.phazeclient.implement.features.modules.other.ChatHelper`
(plus the supporting mixins
`vorga.phazeclient.mixins.NativeImageGetColorInvoker` and
`vorga.phazeclient.mixins.ScreenshotRecorderScreencopyMixin`) is
adapted from [screencopy](https://github.com/ImUrX/screencopy) by
ImUrX, used under the MIT License.

```
The MIT License (MIT)

Copyright (c) 2021 ImUrX contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

---

## Menu panorama packs

The panoramas offered in the client's theme selector are third-party
resource packs, mirrored from Modrinth to this project's GitHub
releases so the in-game downloader has a stable URL. They are
redistributed **unmodified**: the only processing applied is repacking
the six panorama faces into the flat `panorama_0..5.png` layout the
loader expects. No pack has been edited, recoloured or recompressed,
and none of them is bundled inside the mod jar - each is downloaded on
demand only if the user picks it.

### ItsMemed - CC BY-NC-SA 4.0

<https://modrinth.com/user/ItsMemed>

Legacy, 1.13, 1.15, 1.16, 1.17, 1.18, 1.19, 1.19 Night,
1.20 Trails & Tales, 1.21, 1.21.6 Chase the Skies, 1.21.9,
and 1.21.11 Mounts of Mayhem "Panorama with Shaders" packs.

Licensed under the Creative Commons Attribution-NonCommercial-ShareAlike
4.0 International License: <https://creativecommons.org/licenses/by-nc-sa/4.0/>

Phaze Client is distributed free of charge, satisfying the
NonCommercial term. The packs are passed through unchanged, so the
ShareAlike term is met by keeping them under the same license.

### GAMING_SHORTS(RAMA)

- **Classic panorama with shaders** - CC BY 4.0 -
  <https://modrinth.com/resourcepack/classic-panorama-with-shaders>
  <https://creativecommons.org/licenses/by/4.0/>
- **1.20 panorama with shaders (night)** - BSD-2-Clause -
  <https://modrinth.com/resourcepack/1.20-panorama-with-shaders-(night)>

### Lrbs_

- **Shader Panorama For 1.21.5: Spring to Life** - CC BY-ND 4.0 -
  <https://modrinth.com/resourcepack/shaderpanorama1215>
  <https://creativecommons.org/licenses/by-nd/4.0/>

The NoDerivatives term is why this pack, like the others, is mirrored
byte-for-byte rather than adapted.

---

## Inf Chat History (xBackpack/InfChatHistory)

The Longer Chat History feature inside
`vorga.phazeclient.implement.features.modules.other.ChatHelper`
(plus the supporting mixin
`vorga.phazeclient.mixins.ChatHudHistoryLimitMixin`) is adapted from
[InfChatHistory](https://github.com/xBackpack/InfChatHistory) by
xBackpack, released under CC0 1.0 Universal (Public Domain
Dedication). The upstream `ChatComponent` mixin targets Forge yarn
mappings; the Phaze port retargets the Yarn `ChatHud` constant uses
(visible-message cap, message cap, and message-history cap) and adds a
configurable slider plus a per-module toggle.

```
Creative Commons Legal Code

CC0 1.0 Universal

Affirmer hereby overtly, fully, permanently, irrevocably and
unconditionally waives, abandons, and surrenders all of Affirmer's
Copyright and Related Rights and associated claims and causes of
action, whether now known or unknown, in the Work in all territories
worldwide, for the maximum duration provided by applicable law or
treaty, in any current or future medium and for any number of copies,
and for any purpose whatsoever, including without limitation
commercial, advertising or promotional purposes.

THE WORK IS PROVIDED "AS-IS" AND THE AFFIRMER MAKES NO REPRESENTATIONS
OR WARRANTIES OF ANY KIND CONCERNING THE WORK, EXPRESS, IMPLIED,
STATUTORY OR OTHERWISE, INCLUDING WITHOUT LIMITATION WARRANTIES OF
TITLE, MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE,
NON-INFRINGEMENT, OR THE ABSENCE OF LATENT OR OTHER DEFECTS, ACCURACY,
OR THE PRESENT OR ABSENCE OF ERRORS, WHETHER OR NOT DISCOVERABLE.

Full text: https://creativecommons.org/publicdomain/zero/1.0/legalcode
```

## No Hand Sway (O3kar/no-hand-sway)

The No Hand Sway feature inside
`vorga.phazeclient.implement.features.modules.other.ChangeHand`
(plus the supporting mixin
`vorga.phazeclient.mixins.HeldItemRendererNoSwayMixin`) is adapted
from [no-hand-sway](https://github.com/O3kar/no-hand-sway) by O3kar,
licensed under the Apache License, Version 2.0.

```
Copyright (c) O3kar

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
```

## Source attributions

### HealthIndicator.java

```text
MIT License

Phaze port of the "ZakoHealthIndicator" mod by 3ako.
Original source: https://github.com/3ako/ZakoHealthIndicator
Copyright (c) 2023 3ako

Permission is hereby granted, free of charge, to any person obtaining a
copy of this software and associated documentation files (the "Software"),
to deal in the Software without restriction, including without limitation
the rights to use, copy, modify, merge, publish, distribute, sublicense,
and/or sell copies of the Software, and to permit persons to whom the
Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in
all copies or substantial portions of the Software.
THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND.
```

### HitRange.java

```text
MIT License

Phaze port of the "hitrange" mod by uku3lig (uku).
Original source: https://github.com/uku3lig/hitrange
Copyright (c) 2023 uku

Permission is hereby granted, free of charge, to any person obtaining a
copy of this software and associated documentation files (the "Software"),
to deal in the Software without restriction, including without limitation
the rights to use, copy, modify, merge, publish, distribute, sublicense,
and/or sell copies of the Software, and to permit persons to whom the
Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in
all copies or substantial portions of the Software.
THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND.
```

### HitboxCustomizer.java

```text
Hitbox Customizer Module
Based on HitboxPlus by PingIsFun (https://github.com/PingIsFun/hitboxplus)
Licensed under MIT License

Original Copyright (c) 2022 PingIsFun
Modified for Phaze Client
```

### Zoom.java

```text
Zoom module - zoom functionality
Code from ok-boomer by glisco (MIT License)
Copyright (c) 2022 glisco
https://modrinth.com/mod/ok-boomer
```

### HitRangeCircleRenderer.java

```text
MIT License

Phaze port of the "hitrange" mod by uku3lig (uku).
Original source: https://github.com/uku3lig/hitrange

Copyright (c) 2023 uku

Permission is hereby granted, free of charge, to any person obtaining a
copy of this software and associated documentation files (the "Software"),
to deal in the Software without restriction, including without limitation
the rights to use, copy, modify, merge, publish, distribute, sublicense,
and/or sell copies of the Software, and to permit persons to whom the
Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in
all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND.

Modifications (Phaze):
  - Rewired the configuration backing from HitRangeConfig + ukulib
    screens to Phaze's Setting / Module system.
  - Inlined the in-range / random-color decision so callers don't
    have to repeat the HitRangeConfig.color / inRangeColor lookup
    for every entity.
  - The class no longer extends RenderPhase; the constructor that
    existed only to keep the compiler happy about the COLOR_PROGRAM
    constants is replaced by direct constant access on the RenderPhase
    superclass via fully-qualified static reference.
```

### EntityHitboxDebugRendererMixin.java

```text
Based on HitboxPlus by PingIsFun (https://github.com/PingIsFun/hitboxplus)
Licensed under MIT License
Original Copyright (c) 2022 PingIsFun
Modified for Phaze Client.
```

### GameRendererZoomMixin.java

```text
Zoom functionality
Code from ok-boomer by glisco (MIT License)
Copyright (c) 2022 glisco
https://modrinth.com/mod/ok-boomer
```

### NativeImageGetColorInvoker.java

```text
Adapted from screencopy by ImUrX (https://github.com/ImUrX/screencopy).

Copyright (c) 2021 ImUrX contributors
Licensed under the MIT License - see THIRD_PARTY_LICENSES.md
at the project root for the full notice.
```

### ScreenOpenMixin.java

```text
Zoom functionality
Code from ok-boomer by glisco (MIT License)
Copyright (c) 2022 glisco
https://modrinth.com/mod/ok-boomer
```

### ScreenshotRecorderScreencopyMixin.java

```text
Adapted from screencopy by ImUrX (https://github.com/ImUrX/screencopy).

Copyright (c) 2021 ImUrX contributors
Licensed under the MIT License - see THIRD_PARTY_LICENSES.md
at the project root for the full notice.
```

### HitboxRenderUtil.java

```text
Based on HitboxPlus by PingIsFun (https://github.com/PingIsFun/hitboxplus)
Licensed under MIT License
Original Copyright (c) 2022 PingIsFun
Modified for Phaze Client - renders thick custom hitboxes that override vanilla ones
```
