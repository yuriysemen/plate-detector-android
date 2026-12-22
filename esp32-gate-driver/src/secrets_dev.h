#pragma once
// Development defaults, used when src/secrets.h doesn't exist. They are committed, so anyone with
// the repository knows them: fine for the bench, not for a real gate. For a real gate run
//   python3 tools/gen_secret.py > src/secrets.h
// and enter that secret in ResiPark. The same secret is ResiPark's built-in default
// (BleGateProtocol.DEV_SECRET_HEX).
#define GATE_PASSKEY 191776
#define GATE_SECRET_HEX "f814ad0acf967755467ad0d299bc0af6d343d0f1b4311eed3d347ff7a461e9b0"
