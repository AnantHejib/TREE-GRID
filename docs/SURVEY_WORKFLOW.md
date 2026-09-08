# Photos and geotagged tree surveys

## Field workflow

1. Open **Measure trunk diameter**. Tap **Enable geotagging** and grant foreground location access if coordinates are needed. Keep phone location services on. Camera capture still works if location is denied or unavailable.
2. A recent GPS fix with reported accuracy of 100 metres or better is eligible. Fixes more than two minutes old, missing accuracy or invalid coordinates are ignored. The app freezes the fix when capture starts, so walking away before accepting does not move the saved point. No background location permission is requested.
3. Capture a trunk using the existing alignment and distance guidance. The result is automatically saved as unaccepted evidence on the phone.
4. Review the annotated image and quality warnings. **Set or correct tree coordinates** accepts WGS84 decimal latitude and longitude. Manually entered positions are labelled as unverified rather than receiving a fabricated GPS accuracy.
5. **Save to Photos** writes a JPEG to `Pictures/TreeGrid` through Android MediaStore. It retains the annotated detection area, adds measurement details, date, ID and readable coordinates, and writes GPS EXIF when a location exists. Find it in the phone's Photos/Gallery device folders. No broad photo-library or storage permission is required on supported Android 10+ phones.
6. **Save PDF report** opens the Android file picker. Choose the destination for a one-page report containing the annotated photo, DBH, confidence, quality flags, timestamp and location. Open or share it from the Files app. Exports of unaccepted results are labelled accordingly.
7. Tap **Accept measurement** to include the geotagged DBH record in the survey map. **Retake** leaves the previous unaccepted evidence in history but does not add it to the map.
8. Open **Survey map**. Green dots are local records; blue dots are records loaded from the shared service. Tap a dot for DBH, date, coordinates, source and accuracy. Use **Fit trees** to return to the survey extent.

## Location accuracy

Phone GPS records the surveyor's position, not the exact trunk position. Lens-to-bark range is not enough to calculate a tree coordinate without a trustworthy bearing. The app therefore labels phone fixes as estimates and draws their accuracy radius. Correct the coordinates from a surveyed position when a precise tree location is needed. Approximate Android location permission may be too coarse to pass the accuracy filter.

Missing locations are stored as null, never `(0,0)`. Old records remain intact during the Room v1-to-v2 migration and start without location. You can add coordinates to a DBH record in **Saved measurements**. Exported photos/PDFs are snapshots; export again after a correction. App-private evidence is retained separately from gallery exports.

## Shared maps

See [server setup](../server/README.md). The app talks to an authenticated HTTPS API, which accesses PostGIS. PostgreSQL credentials never belong in the APK. Upload is an explicit action and sends only accepted geotagged DBH metadata. Photo and PDF upload is not included.

The Leaflet library is bundled under its BSD licence in `app/src/main/assets/map`. The base map requests visible OpenStreetMap raster tiles and preserves attribution, a TreeGrid user agent and normal HTTP caching. There is no bulk tile downloader. New base-map areas need internet; local dots can still be rendered when tiles are unavailable. For large production use choose a tile provider whose capacity and terms suit the deployment. Review the [OSM tile policy](https://operations.osmfoundation.org/policies/tiles/) and update the privacy notice before release to describe optional geotags, exports, team uploads and map-provider requests.

## Verification on a phone

- Upgrade an installation with existing measurements and confirm history survives.
- Deny location permission, capture and export: the result must say no location, with no fake map point.
- Grant precise location, wait for a fix, capture and walk elsewhere: the capture location must remain unchanged.
- Test with location services off and a stale fix; these must not silently become fresh geotags.
- Correct coordinates, export a JPEG and inspect both the visible footer and EXIF in a gallery that supports location display.
- Save a PDF through the system picker and verify its photo, values and location.
- Test low storage and a missing evidence file; show an export failure without reporting success or retaining an incomplete gallery entry.
- Accept a geotagged DBH record, open the map and tap its dot. An unaccepted retake must not appear.
- On a deployed test server, upload twice and verify a single point; use a read-only token on another phone to load it. Verify a read token cannot upload.
- Test airplane mode: local history and export remain available; the map explains missing tiles and sync failures.

Hardware camera/GPS, MediaStore and PDF picker behaviour require an Android device or emulator. A passing JVM build does not replace these checks.
