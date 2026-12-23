# Repository conventions

- Keep changes focused. Separate implementation, test evidence, and documentation into coherent commits.
- Use Conventional Commits with a lowercase imperative summary, no final period, and a 72-character subject when practical.
- Use only the version number for GitHub release titles, such as `1.5.1` for tag `v1.5.1`.
- Keep the README short. Put build details and measurements in the relevant guide.
- Preserve firmware checks and recovery behavior. Distinguish emulator results, phone observations, and untested routes.
- Keep firmware, media, signing keys, private paths, and device identifiers out of Git. Review captures before committing them.
- Use UTF-8 and LF. Follow the surrounding code style and run the affected tests before committing.
- Follow companion/DESIGN.md and companion/Studio.java tokens when changing Studio UI typography, colors, popups, or spacing.
- On temporary-root phones, hot-swap studio module updates in place (rollback via spatial.sh, wait until no atmos_studio_eq/monitor.sh process remains, update /data/adb/modules/atmos_studio_eq, reactivate via action.sh) instead of rebooting after ksud module install.
