# TPHandler

A professional teleport-management plugin for **Paper/Purpur 1.21.11** built with **Java 21** and **Maven**.

## Features

- **`/home` + `/sethome` + `/delhome`** — Single home per player with economy charges after free sets
- **`/tpa` + `/tpaccept` + `/tpdeny`** — Full TPA system with requests, timeouts, cooldowns
- **Two-Phase TPA Warmup** — 3-second accept countdown + 5-second immobility warmup with BossBars for both players
- **Cancel & Refund** — `/tpa cancel` or `/tpcancel` at any point during the TPA flow; automatic refund on cancel or movement
- **CombatLog Integration** — Blocks teleports during combat via ServicesManager API
- **Dual Economy** — MultiBank (primary, async, cents) with Vault fallback, configurable priority
- **DeathChest Integration** — Paid one-time teleport offer to your death chest after dying
- **Localization** — English (`en_US`), Portuguese (`pt_PT`), and French (`fr_FR`) with per-player language via PlayerSettings
- **SQLite Storage** — Async database access for homes and set counts
- **Highly Configurable** — All warmups, costs, timeouts, and behaviors controlled via `config.yml`

## Commands

| Command | Description | Permission | Cost |
|---------|-------------|------------|------|
| `/sethome` | Set your home location | `tphandler.sethome` | Free for first 5 sets, then 250 each |
| `/home` | Teleport to your home | `tphandler.home` | Free |
| `/delhome` | Delete your home | `tphandler.delhome` | Free |
| `/tpa <player>` | Send a teleport request | `tphandler.tpa` | 400 (charged on accept by default) |
| `/tpa cancel` | Cancel your active TPA | `tphandler.tpa` | — (refunded) |
| `/tpcancel` | Alias for `/tpa cancel` | `tphandler.tpa` | — (refunded) |
| `/tpaccept` | Accept a teleport request | `tphandler.tpaccept` | — |
| `/tpdeny` | Deny a teleport request | `tphandler.tpdeny` | — |
| `/deathchest tp` | Teleport to your death chest | `tphandler.deathchest` | 2000 (configurable) |
| `/tph dc` | Alias for death chest teleport | `tphandler.deathchest` | 2000 (configurable) |
| `/tph reload` | Reload configuration & lang files | `tphandler.admin` | — |

## Bypass Permissions

| Permission | Description |
|------------|-------------|
| `tphandler.bypass.warmup` | Skip teleport warmup |
| `tphandler.bypass.cost` | Skip economy charges (including death chest) |
| `tphandler.bypass.combat` | Bypass combat restrictions |
| `tphandler.bypass.cooldown` | Bypass TPA cooldown |

## TPA Flow (Two-Phase Warmup)

The TPA system uses a state machine with two countdown phases and BossBar feedback for both players:

```
/tpa PlayerB          →  PENDING (request sent, waiting for accept/deny)
/tpaccept (by B)      →  ACCEPT_COUNTDOWN (3s grace period for target)
                          • Target (B) sees BossBar: "Teleporting PlayerA to you in 3s"
                          • Requester (A) gets chat: "PlayerB accepted! Teleporting soon..."
after 3s              →  WARMUP (5s immobility check for requester)
                          • Requester (A) sees BossBar: "Teleporting in 5s — don't move!"
                          • Target (B) sees BossBar: "PlayerA is teleporting to you in 5s"
                          • Movement/damage/combat cancels the teleport with refund
after 5s              →  TELEPORTING → COMPLETED
                          • Requester teleports to target's current location
```

### Cancellation & Refunds

- **During ACCEPT_COUNTDOWN or WARMUP**: Either player can cancel.
  - Requester: `/tpa cancel` or `/tpcancel`
  - Target: `/tpdeny`
- **After teleport executes**: Cancellation is no longer possible.
- **Automatic refund**: If money was charged, it is always refunded on cancel, regardless of reason (movement, combat, manual cancel, disconnect, damage).
- **During PENDING**: The requester can cancel their outgoing request with `/tpa cancel`.

## Configuration (`config.yml`)

### Economy (Dual Provider)

```yaml
economy:
  mode: AUTO                           # AUTO, MULTIBANK, or VAULT
  priority: ["MULTIBANK", "VAULT"]     # Order of preference in AUTO mode
  multibank:
    required: false
  vault:
    required: false
```

- **MultiBank** (preferred): Async API using cents (long). Loaded via `ServicesManager`.
- **Vault** (fallback): Synchronous, uses double. Amounts converted to/from cents with HALF_UP rounding.
- **AUTO** mode picks the first available provider from the priority list and logs why others were skipped.

### Teleport Warmup (Home / DeathChest)
```yaml
teleport:
  warmup-seconds: 5          # Warmup duration for /home and /deathchest tp
  cancel-on-move: true        # Cancel if player moves
  cancel-on-damage: true      # Cancel if player takes damage
  cancel-on-combat: true      # Cancel if player enters combat
  movement-strict: "BLOCK"    # BLOCK or EXACT
  feedback:
    mode: "ACTIONBAR"         # CHAT, ACTIONBAR, BOSSBAR, NONE
    bossbar:
      color: "BLUE"           # BossBar color (also used for TPA BossBars)
      style: "SOLID"
```

### Home System
```yaml
home:
  enabled: true
  sethome:
    free-sets: 5              # Number of free /sethome uses
    cost-after-free: 250.0    # Cost per /sethome after free sets
```

### TPA System
```yaml
tpa:
  enabled: true
  cost: 400.0                        # Cost per TPA
  request-timeout-seconds: 60        # Request expiry
  cooldown-seconds: 10               # Cooldown between requests
  charge-on-request: false           # true = charge on /tpa, false = charge on /tpaccept
  refund-on-deny: true               # Refund if request is denied/expires (charge-on-request)
  accept-countdown-seconds: 3        # Grace period after accept (target BossBar)
  warmup-seconds: 5                  # Immobility warmup for requester (both BossBars)
  show-bossbar-both: true            # Show BossBar to both players during warmup
```

### DeathChest Teleport
```yaml
deathchestTeleport:
  enabled: true
  cost: 2000.0                       # Cost in currency units (200000 cents for MultiBank)
  offerExpiryMinutes: 20             # Offer expires 20 minutes after death
  postDeathWaitSeconds: 60           # 60s delay before teleport becomes usable
  notifyNoChest: false               # Notify if no death chest was found
  command:
    preferDeathchestTp: true          # Register /deathchest tp (falls back to /tph dc on conflict)
    fallbackCommand: "/tph dc"
  bossbar:
    enabled: true
    color: BLUE
    updateTicks: 20
    title: "&eDeathChest TP available in &b{time}s"
  restrictions:
    requireNotInCombat: false
    warmupSeconds: 0                  # 0 = instant teleport
    cancelOnMove: false
```

### CombatLog Integration
```yaml
combatlog:
  deny-if-in-combat: true
  cancel-if-enters-combat-during-warmup: true
  deny-tpaccept-if-target-in-combat: true
  cancel-if-target-enters-combat-during-warmup: true
```

## Economy Integration

### MultiBank (Primary)

TPHandler hooks into MultiBank via reflection (no compile-time dependency). The plugin loads `MultiBankApi` from `ServicesManager` at runtime.

```java
// Loaded via reflection from ServicesManager
MultiBankApi api = Bukkit.getServicesManager().load(MultiBankApi.class);

// Async API — all methods return CompletableFuture
CompletableFuture<Account> future = api.getPrimaryAccount(playerUuid);

// Balance in cents (long)
long balanceCents = account.getBalanceCents();

// Withdraw/deposit via API using account ID
CompletableFuture<TransactionResult> result = api.withdraw(accountId, cents, reason, actorUuid);
```

All amounts are in **cents (long)**. E.g., `2000.00` currency = `200000` cents.

### Vault (Fallback)

If MultiBank is not available, TPHandler falls back to Vault's Economy interface (also via reflection). Amounts are converted between double and cents using `Math.round(amount * 100.0)`.

### Internal Abstraction

All economy operations go through the `EconomyProvider` interface with a unified async API:
- `CompletableFuture<EconomyResult> withdraw(UUID, long cents, String reason)`
- `CompletableFuture<EconomyResult> deposit(UUID, long cents, String reason)`
- `CompletableFuture<Boolean> has(UUID, long cents)`
- `CompletableFuture<Long> balance(UUID)`

## DeathChest Integration

When a player dies and the DeathChest plugin creates a chest:

1. TPHandler queries the DeathChest API for the chest location
2. Player receives a clickable offer message with the cost
3. A BossBar countdown shows the 60-second post-death wait
4. After the wait, player can use `/deathchest tp` (or `/tph dc`) once
5. Payment is charged at teleport time, not on death
6. Offer expires after 20 minutes

Uses timestamps (not tick counters) so disconnects/reconnects are handled correctly.

## CombatLog Integration

TPHandler integrates with the CombatLog plugin via Bukkit's **ServicesManager** (reflection-based):

```java
CombatLogApi api = Bukkit.getServicesManager().load(CombatLogApi.class);
api.isInCombat(player);
api.getRemainingSeconds(uuid);
```

If CombatLog is not installed, all combat checks are gracefully skipped.

## Per-Player Language (PlayerSettings)

If the **PlayerSettings** plugin is installed, each player can have their own language. TPHandler queries `PlayerSettingsApi.getLanguage(uuid)` via reflection. If the returned locale matches a loaded lang file, messages are sent in that language. Otherwise, the global `locale` config setting is used.

### Available Languages

| File | Language |
|------|----------|
| `lang/en_US.yml` | English |
| `lang/pt_PT.yml` | Portuguese (Portugal) |
| `lang/fr_FR.yml` | French |

All `.yml` files in `plugins/TPHandler/lang/` are loaded automatically. You can add custom locales by creating new files there.

## Dependencies

- **Paper/Purpur 1.21.11** (server)
- **MultiBank** (optional — preferred async economy provider)
- **Vault** (optional — fallback economy provider)
- **DeathChest** (optional — death chest teleport feature)
- **CombatLog** (optional — combat tag integration)
- **PlayerSettings** (optional — per-player language selection)

## Building

```bash
mvn clean package
```

The built JAR will be in `target/`. Place it in your server's `plugins/` folder.

## Storage

SQLite database stored in `plugins/TPHandler/tphandler.db`. Tables:
- `player_homes` — Home locations (uuid, world, x, y, z, yaw, pitch)
- `player_home_set_count` — Lifetime home set count per player

