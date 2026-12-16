Test-only TLS material for Vlowstate unit tests (Neue Etappe D).

These certificates and PKCS#12 keystores are self-signed/synthetically generated
test fixtures for the local loopback MQTT test server. They are NOT production
trust anchors and NOT related to any real Victron installation.

- test-ca.pem        Test CA (CN=Vlowstate Test CA 1)
- server-valid.p12   Server cert SAN DNS:localhost, IP:127.0.0.1 (signed by test-ca)
- server-wrong-host.p12  Server cert SAN DNS:wrong.example (signed by test-ca)
- server-untrusted.p12   Server cert SAN DNS:localhost (signed by a different test CA)

Keystore password: testpass
The production trust anchor is app/src/main/res/raw/venus_ca.crt.
