# Penpot web action to MCP tool audit

Date: 2026-12-29
Status: recorded for the server-side MCP API (Phase 3, Task 7)

## Scope

This audit maps each user-facing Penpot web action to the MCP tool that serves
it and the backend RPC command or exporter endpoint behind that tool. Every
server-side tool registered in `PenpotMcpServer.initTools()` appears in the
table below. Plugin and developer tools are listed separately because they run
in the connected editor or a development environment, not against the backend.

Server-side tools call the backend at `POST /api/rpc/command/<name>` unless an
endpoint is noted. Every call carries the user's MCP access token.

## Server-side tool catalog

| Web action | MCP tool | Backend RPC / exporter endpoint | Notes |
|---|---|---|---|
| List teams | `list_teams` | `get-teams` | Dashboard team switcher. |
| Create team | `create_team` | `create-team` | Team name validation applies. |
| Rename team | `update_team` | `update-team` | Team settings. |
| Delete team | `delete_team` | `delete-team` | Team permissions apply. |
| List team members | `list_team_members` | `get-team-users` | Returns members with roles. |
| Change member role | `update_member_role` | `update-team-member-role` | Roles: owner, admin, editor, viewer. |
| Remove member | `remove_member` | `delete-team-member` | Team permissions apply. |
| Invite members | `invite_members` | `create-team-invitations` | One or more emails with a role. |
| List invitations | `list_invitations` | `get-team-invitations` | Pending invitations. |
| Delete invitation | `delete_invitation` | `delete-team-invitation` | Deletes by team and email. |
| List projects | `list_projects` | `get-projects` | Dashboard project list. |
| Create project | `create_project` | `create-project` | In a team. |
| Rename project | `rename_project` | `rename-project` | Dashboard project menu. |
| Delete project | `delete_project` | `delete-project` | Dashboard project menu. |
| Pin or unpin project | `pin_project` | `update-project-pin` | Pin state is per user. |
| List files in project | `list_files` | `get-project-files` | Dashboard project view. |
| List recent files | `list_recent_files` | `get-team-recent-files` | Dashboard recent files. |
| List shared files | `list_shared_files` | `get-team-shared-files` | Same RPC as `list_team_shared_files`; alias binding. |
| List team shared files | `list_team_shared_files` | `get-team-shared-files` | Same RPC as `list_shared_files`. |
| Search files | `search_files` | `search-files` | By team and search term. |
| List deleted files | `list_deleted_files` | `get-team-deleted-files` | Tracked file deletion. |
| Restore deleted files | `restore_files` | `restore-deleted-team-files` | Takes a list of file ids. |
| Permanently delete files | `permanently_delete_files` | `permanently-delete-team-files` | Irreversible. |
| Open file | `get_file` | `get-file` | File metadata and data. |
| Create file | `create_file` | `create-file` | Dashboard new file. |
| Rename file | `rename_file` | `rename-file` | Dashboard file menu. |
| Delete file | `delete_file` | `delete-file` | Moves the file to deleted files. |
| Duplicate file | `duplicate_file` | `duplicate-file` | Copies within the team. |
| Mark file as shared library | `set_file_shared` | `set-file-shared` | Sets or clears the shared flag. |
| File library summary | `get_file_summary` | `get-file-summary` | Library summary of a file. |
| File statistics | `get_file_stats` | `get-file-stats` | Aggregate page and revision stats. |
| Create share link | `create_share_link` | `create-share-link` | Exposes selected pages with comment/inspect permissions. |
| Delete share link | `delete_share_link` | `delete-share-link` | Revokes a share link. |
| List comment threads | `get_comments` | `get-comment-threads` | Per file. |
| Create comment thread | `create_comment_thread` | `create-comment-thread` | Position, frame and content. |
| Reply to comment | `reply_comment` | `create-comment` | Adds a comment to a thread. |
| Resolve comment thread | `resolve_comment_thread` | `update-comment-thread` | Resolves or reopens a thread. |
| List snapshots | `list_snapshots` | `get-file-snapshots` | File version history. |
| Create snapshot | `create_snapshot` | `create-file-snapshot` | Labeled snapshot. |
| Restore snapshot | `restore_snapshot` | `restore-file-snapshot` | Sends the snapshot id as `id`. |
| Rename snapshot | `rename_snapshot` | `update-file-snapshot` | Updates the label. |
| Delete snapshot | `delete_snapshot` | `delete-file-snapshot` | Deletes a saved snapshot. |
| Lock snapshot | `lock_snapshot` | `lock-file-snapshot` | Prevents snapshot expiry. |
| Unlock snapshot | `unlock_snapshot` | `unlock-file-snapshot` | Releases the lock. |
| List file libraries | `list_file_libraries` | `get-file-libraries` | Libraries linked to a file. |
| Library usage | `get_library_usage` | `get-library-usage` | Where a library file is used. |
| Library references | `list_library_references` | `get-library-file-references` | Files referencing a library. |
| Connect library | `connect_library` | `link-file-to-library` | Links a shared library to a file. |
| Disconnect library | `disconnect_library` | `unlink-file-from-library` | Unlinks a shared library. |
| Read file metadata | `get_metadata` | `mcp-get-metadata` | File, page or node with depth and maxNodes. |
| Read design context | `get_design_context` | `mcp-get-design-context` | Design context for file, page or node. |
| Read variable definitions | `get_variable_defs` | `mcp-get-token-defs` | Token names and definitions. |
| Create page | `create_page` | `mcp-apply-design-ops` (`add-page`) | Returns new `revn` and created ids. |
| Rename page | `rename_page` | `mcp-apply-design-ops` (`rename-page`) | Workspace page menu. |
| Delete page | `delete_page` | `mcp-apply-design-ops` (`delete-page`) | Workspace page menu. |
| Reorder page | `reorder_page` | `mcp-apply-design-ops` (`reorder-page`) | Workspace page menu. |
| Create board | `create_board` | `mcp-apply-design-ops` (`add-board`) | Frame or board on a page. |
| Create rectangle | `create_rectangle` | `mcp-apply-design-ops` (`add-rectangle`) | Shape creation. |
| Create ellipse | `create_ellipse` | `mcp-apply-design-ops` (`add-ellipse`) | Shape creation. |
| Create text | `create_text` | `mcp-apply-design-ops` (`add-text`) | Fixed bounds only; no glyph measurement. |
| Create path | `create_path` | `mcp-apply-design-ops` (`add-path`) | Shape creation from path content. |
| Create shapes from SVG | `create_shape_from_svg` | `mcp-apply-design-ops` (`add-svg`) | Inserts SVG markup as shapes. |
| Update shapes | `update_shapes` | `mcp-apply-design-ops` (`update-shape` per op) | One atomic batch. |
| Delete shapes | `delete_shapes` | `mcp-apply-design-ops` (`delete-shape` per op) | One atomic batch. |
| Reparent shape | `reparent_shape` | `mcp-apply-design-ops` (`reparent-shape`) | Moves under a new parent. |
| Reorder shape | `reorder_shape` | `mcp-apply-design-ops` (`reorder-shape`) | Moves within the parent. |
| Clone shape | `clone_shape` | `mcp-apply-design-ops` (`clone-shape`) | Optional offset. |
| Group shapes | `create_group` | `mcp-apply-design-ops` (`group`) | Groups shape ids. |
| Ungroup | `ungroup` | `mcp-apply-design-ops` (`ungroup`) | Dissolves a group or frame. |
| Set layout | `set_layout` | `mcp-apply-design-ops` (`set-layout`) | Flex or grid; backend reflows children. |
| Remove layout | `remove_layout` | `mcp-apply-design-ops` (`remove-layout`) | Removes the layout system. |
| Set child layout | `set_child_layout` | `mcp-apply-design-ops` (`set-child-layout`) | Sizing, margins, absolute positioning. |
| Set grid cell | `set_grid_cell` | `mcp-apply-design-ops` (`set-grid-cell`) | 1-based row and column, spans. |
| Create component | `create_component` | `mcp-apply-design-ops` (`create-component`) | Local library component. |
| Instantiate component | `instantiate_component` | `mcp-apply-design-ops` (`instantiate-component`) | Places an instance. |
| Detach component | `detach_component` | `mcp-apply-design-ops` (`detach-component`) | Breaks the instance link. |
| Delete component | `delete_component` | `mcp-apply-design-ops` (`delete-component`) | Removes a local library component. |
| Add library color | `add_library_color` | `mcp-apply-design-ops` (`add-library-color`) | Local library color. |
| Add library typography | `add_library_typography` | `mcp-apply-design-ops` (`add-library-typography`) | Local library typography. |
| Add token set | `add_token_set` | `mcp-apply-design-ops` (`add-token-set`) | Token library set. |
| Add token | `add_token` | `mcp-apply-design-ops` (`add-token`) | Adds to an existing set. |
| Add token theme | `add_token_theme` | `mcp-apply-design-ops` (`add-token-theme`) | Activates token sets. |
| Apply token | `apply_token` | `mcp-apply-design-ops` (`apply-token`) | Applies a token by name to a shape. |
| Upload image from URL | `upload_image_from_url` | `create-file-media-object-from-url` | Backend downloads the image; `is-local` is true. |
| Upload image bytes | `upload_image` | `POST /api/main/methods/upload-file-media-object` | Multipart upload of base64-decoded bytes. |
| Add image shape | `add_image` | `mcp-apply-design-ops` (`add-image`) | From an uploaded media id. |
| Set image fill | `set_image_fill` | `mcp-apply-design-ops` (`set-image-fill`) | Fills an existing shape from media. |
| Apply design ops batch | `apply_design_ops` | `mcp-apply-design-ops` | Escape hatch; also reaches `update-library-color`, `delete-library-color`, `update-library-typography`, `delete-library-typography` and `set-token-set-active`, which have no dedicated tool. |
| Export screenshot | `get_screenshot` | `get-profile`; exporter `POST /api/export` (`export-shapes`); asset fetch `/assets/by-id/<id>` | PNG image block or SVG text; rejects anonymous profile. |
| Generate code | `generate_code` | `mcp-generate-code` | CSS, HTML or SVG for a page or node; needs `pageId` or `nodeId`. |
| Generate design from URL | `generate_design_from_url` | `get-profile`; exporter `POST /api/export/capture`; asset fetch `/assets/by-id/<id>`; `POST /api/main/methods/upload-file-media-object`; `mcp-apply-design-ops` (`add-image`) | Live web capture placed as an image shape; returns `boardId`, `mediaId`, `revn`, `width`, `height`. |

## Plugin and developer tools

These tools are registered by `PenpotMcpServer.initTools()` under their own
mode gates and do not call the server-side backend API.

| Tool | Registration gate | Execution / endpoint | Notes |
|---|---|---|---|
| `execute_code` | Always | Plugin WebSocket to the connected editor | Runs JavaScript against the Penpot Plugin API. |
| `high_level_overview` | Always | In-process | Returns the instructions document. |
| `penpot_api_info` | Always | In-process | Returns generated Plugin API type docs. |
| `export_shape` | Always | Plugin WebSocket to the connected editor | Live export from the connected tab. |
| `import_image` | Local single-user mode only | Plugin WebSocket plus local filesystem | Disabled in remote and multi-user modes. |
| `cljs_repl` | Development environment, single-user | nREPL | Developer tool. |
| `import_penpot_file` | Development environment, single-user | nREPL | Developer tool. |
| `cljs_compiler_output` | Development environment, single-user | nREPL | Developer tool. |
| `clj_check_parentheses` | Development environment, single-user | Local analysis | Developer tool. |
| `read_taiga_issue` | Development environment, single-user | Taiga API | Developer tool. |

## Out of scope

- Admin console actions: admin-only user and team administration screens,
  error-report administration and other internal admin operations.
- Subscriptions and billing: plan management, invoices, payment methods and
  billing portal actions.
- Templates gallery: browsing and inserting template files.
- Plugin management screens: plugin activation and configuration UI.
- Nitrate-internal actions.
- Text auto-width and auto-height measurement: known spec gap. Server-side
  text creation and updates keep the given bounds; auto-sizing needs the
  connected plugin/editor or explicit dimensions.
- Real-time presence and collaborative sessions (non-goal).
- An OAuth authorization server: MCP authentication stays on the access token
  from Settings > Integrations.
- Code Connect or code-to-canvas import beyond the `generate_design_from_url`
  live screenshot capture.
