# PP Camera quick start

Experimental client mod for Minecraft Java 1.21.1, NeoForge 21.1.248 and Java 21. Use a disposable world. Shutdown can stall after death following a dimension change. Short 4K exposures may be cancelled.

1. Put one built mod JAR in the client instance’s mods directory. No server installation, shader pack or Dream Studio installation is needed. Mods → PP Camera → Config opens credits and author links.
2. F6 opens the finder. F8 takes a photo. Wait for confirmation before leaving. F7 switches mode or cancels exposure. Use the album to find originals under screenshots/PP_Camera.
3. For depth, start at 1920×1080 in first person without shaders. Select native single capture, 0 EV and protected DNG. Disable automatic metering, timer, fixed view, long exposure and pre-capture blur. Wait for pending saves and press P in the finder. Depth capture is limited to 4 MP. Ordinary capture is limited to 16 MP.
4. Select the original PNG, press J then Z and click a visible surface to refocus. Hold Space to compare, I to inspect. Ctrl+Z and Ctrl+Y undo and redo up to 32 changes. Ctrl+1 through Ctrl+3 save recipes to empty slots. Press the corresponding number to recall one. Export to a new PNG.
5. Back up the whole album before updating. Keep all sidecars. Display-derived DNG cannot recover clipped highlights. Single-layer depth cannot resolve everything behind glass. Scene HDR and offline motion blur are unavailable.

[Build](BUILDING.md) · [Contributing](CONTRIBUTING.md) · [License](LICENSE)
