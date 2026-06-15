# MCP Server

YATDG exposes a [Model Context Protocol](https://modelcontextprotocol.io) server so an AI
client (such as Claude) can create, join, query and play games programmatically. It runs
inside the same Spring Boot application as the web game.

## Endpoint

| Path  | Transport |
|-------|-----------|
| `POST /mcp` | JSON-RPC 2.0 over MCP Streamable HTTP |

The endpoint is protected by a Bearer access token. Server-initiated streaming (a `GET`
SSE channel) is not offered — `GET /mcp` returns `405`.

## Authentication — dummy OAuth

The server ships a minimal, in-memory OAuth 2.0 authorization server purely so it can be
added as an authenticated remote MCP server. **There is no real login**: every
authorization request is auto-approved. It implements the parts an MCP client needs:

| Concern | Endpoint / RFC |
|---------|----------------|
| Protected-resource metadata | `GET /.well-known/oauth-protected-resource` (RFC 9728) |
| Authorization-server metadata | `GET /.well-known/oauth-authorization-server` (RFC 8414) |
| Dynamic client registration | `POST /oauth/register` (RFC 7591) |
| Authorization (PKCE, auto-approve) | `GET /oauth/authorize` |
| Token / refresh | `POST /oauth/token` |

An unauthenticated call to `/mcp` returns `401` with a
`WWW-Authenticate: Bearer resource_metadata="…"` header, which kicks off discovery. PKCE
(`S256`) is verified; tokens live for one hour and can be refreshed. Tokens are kept in
memory only, so a restart simply forces the client to re-authenticate.

## Connecting from Claude

Claude drives the whole OAuth handshake (discovery → dynamic registration → authorize →
token) automatically. Just point it at the URL:

- **Claude (web / desktop):** add a custom connector with URL `https://<your-host>/mcp`.
  The host must be reachable over HTTPS; behind an ingress, set
  `server.forward-headers-strategy=framework` (already configured) so the generated OAuth
  URLs use the external scheme/host.
- **Claude Code:** `claude mcp add --transport http yatdg https://<your-host>/mcp`
  (use `http://localhost:8080/mcp` when running locally).

## Tools

| Tool | Arguments | Purpose |
|------|-----------|---------|
| `create_game` | — | Create a game; you become player 0. Returns `gameId` + your `playerId`. |
| `join_game` | `gameId` | Join as player 1; starts the deploying phase. |
| `list_games` | — | List games waiting for a second player. |
| `get_state` | `gameId`, `playerId?` | Full state. With `playerId`, also returns your hand and each unit's legal `validDeployTargets`. |
| `deploy_unit` | `gameId`, `playerId`, `unitId`, `x`, `y` | Queue a hand unit onto a deploy field. |
| `clear_deployment` | `gameId`, `playerId`, `unitId` | Cancel a queued (not-yet-processed) deployment. |
| `end_turn` | `gameId`, `playerId` | End your turn. When both players end, movement and battles resolve and the next round begins. |

A single client can play both sides by creating a game and then joining it. MCP actions
broadcast over the same WebSocket the browser uses, so a human opponent in the web UI sees
MCP-driven moves in real time and vice-versa.

## Typical flow

1. `create_game` → `gameId`, player-0 `playerId`.
2. `join_game` → player-1 `playerId` (yourself, to play both sides, or share `gameId`).
3. `get_state` → inspect the board, your hand, and each unit's `validDeployTargets`.
4. `deploy_unit` → queue units onto deploy fields (repeat as desired).
5. `end_turn` for each player.
6. Poll `get_state` until `phase` returns to `DEPLOYING` (next round) or becomes `FINISHED`.

See [GAME_LOGIC.md](GAME_LOGIC.md) for unit stats, the board layout and combat rules.
