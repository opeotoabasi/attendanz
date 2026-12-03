# Sample attestation chains

Real Android key attestation chains (leaf first), copied from Google's
[android-key-attestation](https://github.com/google/android-key-attestation) repository,
`src/test/resources/pem/algorithm_EC_SecurityLevel_{TEE,StrongBox}/cert0-3.pem`
(Apache License 2.0). Their attestation challenge is `abc`.

- `google-sample-ec-tee.pem`: a TEE key that needs no user authentication; chains to
  Google's RSA root (the 2016 certificate of the same key that is in
  `src/attendanz/attestation_roots.pem`).
- `google-sample-ec-strongbox.pem`: one certificate is not strict DER, and the
  `cryptography` library refuses it. Kept to prove such chains are flagged, not crashed on.
