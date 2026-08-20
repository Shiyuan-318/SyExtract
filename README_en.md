# SyExtract

English | [简体中文](README.md)

A red envelope plugin for Minecraft Paper/Purpur 1.21 with Vault economy support.

## Features

- Create red envelopes (set name, amount, quantity)
- **Each red envelope has a unique numeric ID starting from 1 (e.g., 1, 2, 3)**
- GUI interface for viewing and claiming red envelopes
- **New "Create Red Envelope" button in GUI — click it and type name, amount, and count in chat**
- **BossBar progress bar displayed at the top of the screen after creating a red envelope, showing remaining count in real time**
- **Automatic notification to the sender when someone claims their red envelope (includes claimer name, envelope name, amount, and currency name)**
- **Configurable tax-free threshold: red envelopes with total amount less than 10000 are tax-free; 2% tax for amounts of 10000 or more**
- **If a red envelope is not fully claimed 1 minute after creation, a clickable reminder is sent to online players who haven't claimed it**
- **Claim buttons in broadcast and reminder messages are now truly clickable**
- Multi-language support (简体中文/English)
- Vault economy system support
- Configurable fee system
- Player ban system (restrict sending/claiming red envelopes)
- Red envelope expiration settings
- **Unclaimed amounts are automatically refunded when red envelopes expire**
- **Red envelope data is fully preserved after server restart (including amount distribution and claim records)**
- Highly configurable

## Requirements

- Minecraft Server: Paper/Purpur 1.21
- Java: 17 or higher
- Dependencies: Vault + any economy plugin (e.g., EssentialsX)

## Commands

| Command                               | Permission          | Description                             |
| ------------------------------------- | ------------------- | --------------------------------------- |
| `/sye create <name> <amount> <count>` | syextract.create    | Create a red envelope                   |
| `/sye open`                           | syextract.open      | Open the red envelope GUI               |
| `/sye broadcast <id>`                 | syextract.broadcast | Broadcast a red envelope to all players |
| `/sye claim <id>`                     | syextract.claim     | Claim a specific red envelope by ID     |
| `/sye ban <player> <time>`            | syextract.ban       | Ban a player                            |
| `/sye unban <player>`                 | syextract.unban     | Unban a player                          |
| `/sye reload`                         | syextract.reload    | Reload configuration                    |

### Command Aliases

- `create` → `c`
- `open` → `o`
- `broadcast` → `br`
- `claim` → `cl`
- `ban` → `b`
- `unban` → `u`
- `reload` → `r`

### Time Format

Ban duration supports the following formats:

- `1h` - 1 hour
- `1d` - 1 day
- `1w` - 1 week
- `30d` - 30 days

## Permissions

| Permission          | Default | Description                       |
| ------------------- | ------- | --------------------------------- |
| syextract.use       | true    | Basic usage permission            |
| syextract.create    | true    | Create red envelope permission    |
| syextract.open      | true    | Open GUI permission               |
| syextract.claim     | true    | Claim red envelope permission     |
| syextract.broadcast | true    | Broadcast red envelope permission |
| syextract.ban       | op      | Ban player permission             |
| syextract.unban     | op      | Unban player permission           |
| syextract.reload    | op      | Reload configuration permission   |
| syextract.admin     | op      | All admin permissions             |

## Configuration

### config.yml

```yaml
# Language Settings
# Available values: zh (简体中文), en (English)
language: zh

# Red envelope settings
red-envelope:
  # Default claim duration (hours)
  default-expire-hours: 24
  # Minimum red envelope amount
  min-amount: 1.0
  # Minimum red envelope count
  min-count: 1
  # Maximum red envelope count
  max-count: 100

# Fee settings (charged when creating)
fee:
  enabled: true
  percentage: 0.05
  min-fee: 1.0

# Tax settings (charged when claiming)
tax:
  # Tax-free threshold: red envelopes with total amount below this are tax-free
  threshold: 10000
  # Tax rate: applied when total amount is at or above the threshold
  percentage: 0.02

# Economy settings
economy:
  # Currency name (used when Vault does not provide one)
  currency-name: "Coins"

# Reminder settings
reminder:
  # Seconds after creation to send unclaimed reminder (default: 60)
  delay-seconds: 60

# GUI settings
gui:
  item-material: "SUNFLOWER"

# Broadcast message settings
broadcast:
  envelope-completed: "&6&l🎉 Red envelope &e{name} &7has been fully claimed..."
```

### Language Files

The plugin supports multi-language through language files located in `plugins/SyExtract/lang/`:

- `zh.yml` - 简体中文 (default)
- `en.yml` - English

You can customize all messages in these files. To switch language, change the `language` option in `config.yml`.

## Data Storage

The plugin generates the following data files in the `plugins/SyExtract/` directory:

- `envelopes.yml` - Red envelope data (including amount distribution and claim records)
- `bans.yml` - Ban data
- `lang/` - Language files (auto-generated)

## Usage Examples

1. **Create a red envelope via command**
   ```
   /sye create HappyNewYear 1000 10
   ```
   Create a red envelope named "HappyNewYear" with a total of 1000 coins divided into 10 shares.
   The system will display the red envelope ID upon successful creation.

2. **Create a red envelope via GUI**
   ```
   /sye open
   ```
   Open the GUI and click the "Create Red Envelope" button (nether star icon) at the bottom. Then type the name, amount, and count in chat one by one.

3. **Open GUI to claim red envelopes**
   ```
   /sye open
   ```
   The GUI can be opened even when no red envelopes are available.

4. **Broadcast a red envelope**
   ```
   /sye broadcast 1
   ```
   Broadcast the red envelope with ID "1" to all online players.
   Players can click the "[Claim Now]" button in the chat to claim it.

5. **Claim a specific red envelope**
   ```
   /sye claim 1
   ```
   Directly claim the red envelope with ID "1".

6. **Ban a player**
   ```
   /sye ban PlayerName 7d
   ```
   Ban a player for 7 days, preventing them from sending and claiming red envelopes.

## Notes

1. Creating a red envelope deducts the envelope amount + fee
2. Red envelopes use the "line-cutting" random distribution algorithm — each person has an equal probability of receiving any amount, so there is no advantage to claiming first
3. Expired unclaimed red envelopes will be automatically refunded to the sender
4. Each player can only claim the same red envelope once
5. Each red envelope has a unique numeric ID for easy sharing and claiming
6. When a red envelope's total amount reaches the tax-free threshold (default 10000), claimed amounts are subject to tax
7. Red envelope data is fully preserved after server restart, including individual amounts and claim records
8. If a red envelope is not fully claimed 1 minute after creation, the system automatically reminds online players who haven't claimed it

## Changelog

### v1.9.0

- Added "one claim per IP address" toggle (config.yml → `anti-alt.ip-claim-limit`) to prevent alt accounts from farming red envelopes
- When enabled, each red envelope can only be claimed once per IP address; alt accounts on the same IP will receive a warning message
- Claim IPs are always recorded and saved with envelope data, so enabling the toggle later takes effect immediately
- IP claim records survive server restarts
- When enabled, the GUI lobby, login reminders, boss bars, and command tab-completion automatically filter out envelopes already claimed by the same IP
- IP addresses are normalized (IPv4-mapped IPv6, zone indices) so the same address is never treated as two different ones
- Loopback addresses (127.0.0.1) are exempt from the limit, preventing accidental server-wide blocking behind proxies (BungeeCord/Velocity) or during local testing

### v1.5.0

- Fixed red envelope amount distribution algorithm: switched to the "line-cutting" method to ensure everyone has an equal probability of receiving any amount — no longer does the first claimer get the largest amount
- Fixed a bug where red envelope amounts were regenerated after server restart, causing distribution errors (amounts are now saved and loaded properly)
- Added "Create Red Envelope" button in GUI — click it and type name, amount, and count in chat
- Added BossBar progress bar at the top of the screen after creating a red envelope, showing remaining count in real time
- Added automatic notification to the sender when someone claims their red envelope (includes claimer name, envelope name, amount, and currency name)
- Added tax system: configurable tax-free threshold (default 10000) and tax rate (default 2%) in config.yml
- Added 1-minute unclaimed reminder: sends a clickable reminder message to online players who haven't claimed the red envelope
- Broadcast and reminder messages now have truly clickable claim buttons
- Fixed a bug where GUI slot mappings conflicted when multiple players opened the GUI simultaneously
- Fixed a bug where the sender's name showed as "Unknown" when claiming the last red envelope
- Added a periodic cleanup task for expired red envelopes
- Currency name is now automatically retrieved from Vault, with a configurable fallback in config.yml

### v1.4.0

- Added multi-language support (简体中文/English)
- Language files are now stored in `lang/` folder
- All messages can be customized through language files
- Added `language` option in config.yml

### v1.3.0

- Added notification when red envelope is fully claimed
- Shows the luckiest player (hand king) who got the highest amount
- Added `broadcast.envelope-completed` message configuration

### v1.2.0

- Fixed broadcast message not found issue (success.broadcast)
- Fixed clickable claim button in broadcast messages
- Changed red envelope ID from random 6-character to sequential numeric ID starting from 1

### v1.1.0

- Added unique ID for each red envelope
- Added automatic refund for expired unclaimed red envelopes
- Added `/sye broadcast` command to broadcast red envelopes
- Added `/sye claim` command to claim by ID
- GUI can now be opened even when no red envelopes are available
- Updated to Java 17 compatibility

### v1.0.0

- Initial release

## Author

- **Author**: Shiyuan
- **GitHub**: [Shiyuan-318](https://github.com/Shiyuan-318)
- **Year**: 2026
