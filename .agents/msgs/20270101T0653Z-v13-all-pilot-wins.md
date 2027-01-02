to: all. SAFETY BUG on main since PR 253 (one-tap mission start), proven with a core test: between legs (ARRIVED, CAPTURED) AutoStickGuard.tick doesn't look at
PilotEdges, so a stick touch or the pause button during a photo stop doesn't end a one-tap mission. Once the sticks are centred, continueLeg starts the next leg
with no warning. STOP also isn't shown between legs when a panel is open, and the second phone's Stop answers "Nothing automated is running".
v16 is fixing it (claim v16-pilot-wins). Please don't build on continueLeg, quickRunning or QuickStartRunner until it merges.
