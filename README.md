# Magic Carpet

An enchanted rug for [Paper](https://papermc.io/) servers. Carry it in either hand,
jump, and it unfurls beneath you — then fly until you settle back down to the ground.

Play it on **`play.xpfarm.org`** (Java Edition and Bedrock Edition via Geyser).

## How it works

1. Craft the rug, or receive one from `/carpet give`.
2. Hold it in **either hand** (off-hand preferred). On the ground it is an ordinary held item.
   Bedrock clients cannot place arbitrary items in the off-hand at all, so main-hand carry is
   the only way carpet flight is reachable for them.
3. **Jump.** The carpet unfurls and flight begins.
4. **Fly normally** — the carpet grants flight, so you steer with your usual movement keys.
5. **Sneak** to lose altitude. Touching the ground stows the carpet back into your hand.

Servers wanting the older feel can set `flight.java-mode: seated` in `config.yml`, which renders
the rider in the sitting pose and cruises them in the direction they look. It is not the default:
being seated makes the rider a passenger of an invisible mount, and that single fact caused every
serious bug found in v0.1.0 — see `docs/field-reports/`.

A charge drains while you are airborne and refills while you stand on the ground.
Run it dry in mid-air and the carpet vanishes — you will fall, and the landing counts.

Permission, world and WorldGuard-region rules are checked when you deploy and again once a
second while you fly. If flight stops being allowed (the permission is revoked, or you fly into
a disabled world or a no-flight region), the carpet is stowed and that fall does no damage.

## Commands

| Command | Permission | Description |
| --- | --- | --- |
| `/carpet give [player]` | `magiccarpet.admin` | Issue a rug |
| `/carpet off` | — | Dismiss your carpet in mid-air |
| `/carpet reload` | `magiccarpet.admin` | Reload configuration |

Alias: `/magiccarpet`.

## Permissions

| Node | Default | Gates |
| --- | --- | --- |
| `magiccarpet.use` | `true` | Deploying a carpet and staying airborne (rechecked every second) |
| `magiccarpet.craft` | `true` | Crafting the rug |
| `magiccarpet.admin` | `op` | `/carpet give`, `/carpet reload` |

## Java and Bedrock

Java players ride seated. Bedrock players fly standing by default, because of two
open Geyser bugs where a Bedrock rider's camera fails to update on a server-moved
mount. Both editions are configured symmetrically and either can be switched:

```yaml
flight:
  java-mode: seated       # seated | standing
  bedrock-mode: standing  # seated | standing
```

See [`docs/superpowers/specs/2026-07-21-magic-carpet-design.md`](docs/superpowers/specs/2026-07-21-magic-carpet-design.md)
for the full design and the upstream issues behind that default.

## Building

Requires JDK 25 and Maven.

```bash
mvn --batch-mode --no-transfer-progress clean verify
```

The releasable JAR is written to `target/magic-carpet-<version>.jar`.

## Requirements

- Paper 26.1.2 build 74 or compatible
- Java 25
- Optional: WorldGuard (region restrictions), Floodgate (Bedrock edition detection)

Neither optional dependency is required. Without Floodgate, every player is treated
as Java Edition.

## License

[GNU Affero General Public License v3.0 or later](LICENSE). Copyright © 2026 Carmelo Santana.
