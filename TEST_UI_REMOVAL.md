# In-app development tools removed

The application remains PhoneCam Link 1.1.30+34. Rebranding is not applied.

Removed from both Standard and Advanced camera controls:
- Copy camera diagnostics and Share diagnostics.
- Check camera compatibility, including automatic first-launch presentation.
- Lens visual test, covered-lens recordings and alternate preview experiments.

The native method-channel endpoints, test activities, export helper, diagnostic
FileProvider and exclusive recording helpers are removed as well. Existing stored
camera preferences are retained. Normal catalogue discovery and startup lens/FPS
verification remain active. Internal camera/decoder logging remains for debugging;
there is no user-facing test or diagnostic export feature.

Developer regression tests for remaining application behavior are retained. Tests
exclusive to deleted features were removed and the existing camera-controls test
now verifies that development actions are absent in both interfaces.

Historical validation and diagnostic documents describe older builds. See
validation/test-ui-removal for the current patch, source audit and checks.
