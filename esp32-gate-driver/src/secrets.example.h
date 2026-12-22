#pragma once
// Copy to secrets.h (git-ignored) and fill in, or run: python3 tools/gen_secret.py > src/secrets.h

// 6-digit PIN typed on the phone when it pairs with the gate controller.
#define GATE_PASSKEY 123456
// 32-byte shared secret as 64 hex chars. Enter the same text in ResiPark → Gate controller.
#define GATE_SECRET_HEX "0000000000000000000000000000000000000000000000000000000000000000"
