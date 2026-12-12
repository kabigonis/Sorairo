# Third-party material

## Omarchy themes

`app/src/main/assets/omarchy-themes.txt` holds the color palettes (`colors.toml`)
of Omarchy's built-in themes, copied from https://github.com/omacom/omarchy.

MIT License

Copyright (c) David Heinemeier Hansson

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

## Omalauncher

The way Sorairo reads an Omarchy `colors.toml` and fills in the colors an older
theme leaves out follows the approach of Omalauncher,
https://github.com/SimonSchubert/omalauncher.

MIT License

Copyright (c) 2026 Simon Schubert and contributors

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

## Aether

The palette engine in `app/src/main/java/com/kabigonis/sorairo/palette/` is a Kotlin port of the
color-extraction engine of Aether, https://github.com/omacom/aether (the Go packages
`internal/extraction` and `internal/color`): OKLab median-cut quantization, background/foreground
and ANSI slot assignment, the chromatic and monochrome paths, and the 23 extraction modes. Each
ported file names the Aether source file it comes from. Only code was ported; no Aether assets
(logos, icons, images) are used.

MIT License

Copyright (c) 2026 omacom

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

## Wallpapers

Wallpaper images from community and Omarchy themes are downloaded when a theme is installed or applied, subject to the wallpaper download network setting. Downloaded images stay on the device and are not bundled with or committed to the app. The images remain the property of their respective authors, and credits are shown in the wallpaper page.

## Wallhaven

Wallhaven images remain the property of their respective uploaders. Sorairo downloads an image only when the user requests it, for personal use, and displays a Wallhaven credit in the wallpaper library.

## Community themes

The browser reads the theme list and screenshots from https://omarchy.org/themes when opened, and downloads only a theme's palette file (`colors.toml`, or `alacritty.toml` for older themes) from its GitHub repo when the user taps install. Nothing is bundled and nothing from a theme is executed. Themes and screenshots belong to their authors. The approach follows Omalauncher (see above).

## ASCII Magic (halftone network graph)

The halftone-dot network graph in the monitor window (`HalftoneGrid.kt`, `NetGraphView` in `MonitorViews.kt`) is a port of ideas and code from ASCII Magic's `runtime/canvas.js` (`paintTone`: dot sizes, 4x4 Bayer dithering, dot density) and `pieces/network-traffic.js` (graph layout). Source: https://github.com/kailashsr38/ascii-magic-art (the URL given in that project's `package.json`). Only the MIT-licensed runtime and the network-traffic layout are used; the piece's simulated numbers, its other pieces and anything from ascii-magic.com are not. Sorairo draws the graph natively from real device traffic counters and works offline.

MIT License

Copyright (c) 2026 ASCII Magic (ascii-magic.com)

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
