-- PWA issue P-14 follow-up. A browser tablet runs the build it last activated, and since the
-- service worker waits for the operator, two tablets can run different builds for days. The
-- tablet now sends its build with the backlog report, and «نشست‌های اپ موبایل» ("mobile app
-- sessions") shows it beside the session. Null: an older build that does not send it.
ALTER TABLE api_sessions ADD COLUMN app_version varchar(64);
