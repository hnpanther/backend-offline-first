-- Issue R-12. The bootstrap administrator is created as admin / admin123, and nothing made
-- anybody change it: the startup warning cannot see a password hash, and a reminder in a guide
-- is read once.
--
-- A flagged user can open only the password page in the panel, and the tablet API refuses to
-- issue them a token, until they choose a new password. AdminBootstrapRunner sets the flag
-- on the account it creates. On every start, ShippedAdminPasswordProbe also sets it for any
-- active local administrator whose password is still the shipped one, which covers
-- installations that ran before this column existed. Any password change clears it.
ALTER TABLE users ADD COLUMN must_change_password boolean NOT NULL DEFAULT false;
