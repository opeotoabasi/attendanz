"""Make the admin password hash for the stats screen (ADR 0035).

    uv run python scripts/admin_password.py

Asks for the password twice (nothing is shown or saved) and prints one line. Put that line in
the host's settings as ATTENDANZ_ADMIN_PASSWORD_HASH, with ATTENDANZ_ADMIN_EMAILS set to the
email of your own account. Never put the password or the hash in the repo or in chat.
Use a long passphrase that nobody could guess from your name or username.
"""

import getpass
import sys

from attendanz.admin import MIN_LENGTH, hash_password


def main() -> None:
    first = getpass.getpass("Admin password: ")
    if len(first) < MIN_LENGTH:
        sys.exit(f"Use at least {MIN_LENGTH} characters.")
    if first != getpass.getpass("Again: "):
        sys.exit("They do not match.")
    print(hash_password(first))


if __name__ == "__main__":
    main()
