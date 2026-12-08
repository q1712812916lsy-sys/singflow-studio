# Verification record

Date: 2026-12-07. Version: 0.2.0.

## Current release

- `npm test`: 4 coordinate-geometry tests passed.
- `npm run build`: Vue/TypeScript checking and Vite production build passed after the prompt-preview update.
- `mvn verify`: 19 tests passed, 0 failures, 0 errors, 0 skipped (12 integration tests, 4 image-region/direction tests, 3 template compiler tests).
- Integration tests cover source-image regions, portrait crops, scene and expression fields in an actual local HTTP request, old project JSON compatibility, stale image-region rejection, and capability checks that block unsupported scene/expression requests before task submission.
- The packaged 0.2.0 JAR started with Java 21 and served the compiled frontend on `127.0.0.1:8710`.
- Browser checks uploaded a generated two-region test image, drew separate A/B regions, entered scene transitions, camera/light instructions and distinct expressions/actions, saved and reloaded the project, and confirmed the saved fields and markers were restored.
- The independent complete-prompt dialog opens without a configured execution endpoint or song. The displayed prompt includes both roles and all direction fields. Clipboard content was checked after clicking Copy.
- Browser checks confirmed that the media-only template reports unsupported region/scene/expression capabilities and disables task submission.
- No paid or real inference endpoints were called. The two-region image is a geometry fixture; these checks do not establish real facial recognition, lip-sync quality or scene/identity consistency from a model.

## Earlier 0.1.0 verification

The following checks were recorded for the initial release; they were not repeated as part of the 0.2.0 browser checks.

- `npm run build`: Vue/TypeScript checking and Vite production build passed.
- `mvn verify`: 12 tests passed, 0 failures, 0 errors, 0 skipped (9 integration tests, 3 template compiler tests).
- Packaged JAR started with Java 21.0.8 and served the compiled frontend on `127.0.0.1:8710`.
- Browser checks exercised adding a second performer, turn allocation, saving, missing-input blocking, endpoint configuration, and actual image/audio uploads.
- A browser-created media-validation task produced a playable 4-second MP4 at 720×1280. The browser reported readyState 4 and no media error. Its download link returned the file successfully.
- The duration-input blur regression found in browser testing was fixed and rechecked: a 4-second setting persisted and updated the selected window and performer track.
- A 390px responsive viewport was checked. A header-button overflow was fixed; the final DOM check reported no elements overflowing the client width. The temporary viewport override was reset afterward.
- API and ComfyUI protocol tests use local HTTP test servers, generated audio/video fixtures and real FFmpeg processing. They verify transport and pipeline behavior; they do not claim real model lip-sync quality.
- No paid generation endpoints were called. No private portraits, copyrighted songs or external account credentials were required for verification.

Detailed scope and operational limits: [README](README.md). Real provider and model quality validation remains dependent on the actual workflow/API chosen by the user.
