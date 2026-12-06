# NeoList — UX & Material 3 Design Specification

## 1. Visual Identity: Neo Palette in Material 3

NeoList is a native **Jetpack Compose + Material 3** Android app that translates the Neo ecosystem's calm, high-contrast emerald/sage palette (`NeoUI` tokens) directly into Material 3 `ColorScheme` roles.

### 1.1 Material 3 Color Token Mapping

| Material 3 Role | Light Theme (Hex) | Dark Theme (Hex) | Neo Source Token |
|---|---|---|---|
| `primary` | `#176B58` | `#4FB79B` | `--neo-color-accent` |
| `onPrimary` | `#FFFFFF` | `#06110D` | `--neo-color-accent-contrast` |
| `primaryContainer` | `#CFE7DF` | `#0F5143` | `--neo-primitive-green-100` / `800` |
| `onPrimaryContainer` | `#0B3B31` | `#E4F1ED` | `--neo-primitive-green-900` / `50` |
| `secondary` | `#3F514A` | `#8FA79D` | `--neo-text-secondary` / `muted` |
| `secondaryContainer` | `#EDF3F0` | `#1B2823` | `--neo-surface-muted` |
| `background` | `#F6F8F7` | `#0E1512` | `--neo-surface-canvas` |
| `surface` | `#FFFFFF` | `#16201C` | `--neo-surface-raised` |
| `surfaceVariant` | `#EDF3F0` | `#1B2823` | `--neo-surface-muted` |
| `onBackground` / `onSurface` | `#111A17` | `#E6F0EB` | `--neo-text-primary` |
| `onSurfaceVariant` | `#3F514A` | `#B6CBC2` | `--neo-text-secondary` |
| `outline` | `#5A6C64` | `#7D9A8E` | `--neo-border-control` |
| `outlineVariant` | `#D8E2DD` | `#2A3A34` | `--neo-border-default` |
| `error` | `#B3261E` | `#FFB4AB` | `--neo-color-danger` |
| `errorContainer` | `#FBE7E5` | `#2B1715` | `--neo-color-danger-subtle` |

- **Dynamic Color (`Material You`):** Disabled by default so NeoList retains Neo's crisp emerald identity out of the box, with a user toggle in Settings.
- **Shapes:** Material 3 rounded geometry aligned with Neo radii (`small = 8.dp`, `medium = 12.dp`, `large = 16.dp`, `extraLarge = 24.dp`).

---

## 2. Core UX Principles for Couples

1. **Zero-Friction Capture:** Opening the app lets you add a task or grocery item in **2 taps** via a persistent Material 3 `FloatingActionButton` -> `ModalBottomSheet` with auto-focused text field, workspace pill (`Personal` vs `Home`), and quick chips (`Today`, `Assign to Partner`).
2. **Instant Space Switching (No Deep Menus):**
   - Top app bar features a clean **Workspace Switcher Pill** (`All` | `Personal` | `Home` + subtle partner avatar indicator).
   - Clear visual distinction so a user always knows whether an item is private (`Personal` lock/person icon) or shared (`Home` people badge).
3. **Clear Ownership & Partner Attribution:**
   - Tasks in shared spaces show compact avatar/initials chips (`Alex`, `Sam`, or `Anyone`) and subtle attribution (`Added by Sam`).
   - One-tap "Claim / Assign to me" chip on unassigned shared tasks.
4. **Purpose-Built Shopping & Household Lists:**
   - Lists with `kind = shopping` auto-group checked items into a collapsible *"Checked (N)"* section at the bottom, keeping active items clean and enabling instant re-check next week.
   - Quantity pill (`2 L`, `500g`) inline on the trailing side; single tap toggles check with optimistic haptic feedback.
5. **Calm Sync Visibility:**
   - Top bar displays a compact status icon/chip only when relevant: subtle cloud-check when synced, spinner when pushing/pulling, amber offline pill (`Offline · 3 pending`) when disconnected, or error badge if action needed.
6. **Avoid Project-Management Bloat:**
   - No Gantt charts, Kanban swimlanes, story points, or nested permission trees. Keep surfaces focused on *Today*, *Tasks*, *Lists*, and *Spaces*.

---

## 3. Primary Navigation Architecture (Material 3)

Bottom `NavigationBar` (3 concise top-level destinations):
1. **Tasks** (`Today` / `Upcoming` / `Completed` filter chips + workspace filter)
2. **Lists** (Card grid/list of personal & shared lists: Groceries, Packing, Weekend Chores)
3. **Spaces** (Personal & Shared workspace settings, invite partner via code/link/QR, sync diagnostics, server & account settings)
