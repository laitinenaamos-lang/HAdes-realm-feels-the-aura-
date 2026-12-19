# HadesRealm (companion plugin for HadesMedallion 1.5.1)

Needs: Paper 1.21.4, ProtocolLib 5.3+, HadesMedallion-1_5_1.jar (unchanged). Drop all three in /plugins.
Build: `mvn package` -> target/HadesRealm-1.0.0.jar

"In Hades" = whatever HadesMedallion itself treats as true invisibility (holding the medallion, not in combat).

What it does while a player is in Hades
- Red border-style tint at all times (per-player border kept 1 block from you), night sky
- Only they hear creeper hiss / cave / vex / phantom sounds at random
- Every sound they hear is quieter, lower pitched and echoes twice
- Hades players see each other and themselves as black "null"-skin shadows, black corrupted names,
  no armor/items (medallion stays), no effect swirls or other particles, sparse black aura + trail
- Hades players can't damage each other (armor/effects still work normally)
- Everything non-Hades gets a translucent afterimage trail (players + mobs) in their view
- On leaving Hades, everything goes back to normal

Tuning constants: Blur (RANGE, MAX_TRACKED, LAGS, STEP), RealmPackets (MUFFLE_VOLUME, MUFFLE_PITCH),
RealmEffects (ambient chance 28%/s, particle counts).
