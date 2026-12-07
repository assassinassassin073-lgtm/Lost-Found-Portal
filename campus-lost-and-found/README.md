# Lost & Found: Smart Item Recovery Portal

A responsive, privacy-first campus web application built with a three-layer architecture:
- **Presentation Layer**: Responsive HTML5, CSS3, Bootstrap 5, and modular ES6 JavaScript (`public/`).
- **Application Layer**: Modular Java 25 HTTP server (`src/app/`) with PBKDF2 password hashing, HttpOnly cookie sessions, role-based access control (RBAC), magic-byte image upload validation, and audit logging.
- **Data Layer**: Relational SQLite 3 database (`data/lost_and_found.db`) accessed via Java 25 Foreign Function & Memory API (`winsqlite3.dll`).

## Database Schema
- `users`: `user_id`, `name`, `email`, `password_hash`, `role`
- `items`: `item_id`, `user_id`, `type`, `title`, `category`, `description`, `date`, `location`, `status`
- `claims`: `claim_id`, `item_id`, `claimant_id`, `reason`, `claim_status`, `handover_note`, `created_at`
- `item_images`: `image_id`, `item_id`, `file_path`
- `activity_log`: `log_id`, `user_id`, `action`, `created_at`
- `sessions`: `token`, `user_id`, `expires_at`

## Running the Application
```powershell
.\run.ps1
```
Then open `http://127.0.0.1:8080` in your browser.

## Demo Accounts (Pre-seeded)
- **Admin**: `admin@campus.edu` / `Admin@123`
- **Student**: `aarav.sharma@campus.edu` / `Student@123`
- **Student**: `maya.lin@campus.edu` / `Student@123`
- **Staff**: `david.chen@campus.edu` / `Staff@123`
