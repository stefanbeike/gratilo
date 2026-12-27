# Gratilo – SCT-Web in der Sandbox

Stand 27.12.2026 · Grundlage ist das Umsetzungskonzept 1.2 vom 20.12.2026 · Branch `feature/stripe-sct-sandbox`

**Der neue Webpfad ist standardmäßig ausgeschaltet.** Die lokalen Tests liefern keine Freigabe für Echtgeld, Arbeitnehmerkonten oder die Preisvereinbarung.

## Änderungen gegenüber main

| Bereich | Bisher | Mit aktivem SCT-Webpfad |
|---|---|---|
| Einzelprofil | Direct Charge im verbundenen Konto | Plattform-Checkout und eine eingefrorene Transferzeile |
| Pool | SCT mit pauschalem Prozentsatz und Verteilung des Nettobetrags | SCT mit 1–8 aktiven Anteilen, Staffel und getrennter Brutto- und Gebührenverteilung |
| Preisbestätigung | Vergleich der erwarteten Beträge | Zusätzlich gespeicherte Quote mit Ziel, Mitgliedschaften, Gewichten, Tarif, Summen und Ablauf |
| Gast | Je nach Konfiguration freiwilliger Zusatzbetrag oder Ausgleich | Betrag, Abzug, Satz, Anzahl und Rest vor Weiterleitung. Kein Ausgleich |
| Zahlungsnachweis | Statusabfrage konnte eine Session direkt buchen | V19 wartet auf den signierten Webhook. Der Worker prüft Session, Intent und Capture |
| Verlauf | Teamtransfers und persönliche Zahlungen | Einzel-SCT erscheint im persönlichen Verlauf. Interne Allokationen und Quote-Schlüssel bleiben serverseitig |

Java 21, Micronaut, Hibernate/JPA und Liquibase bedienen die PostgreSQL-Schemas `payment_mgmt` und `user_mgmt`. Das Webfrontend nutzt React, TypeScript und Vite. Der bestehende HTTP-Client setzt für Checkout und Transfers `Stripe-Version: 2026-09-30.endive`. Es gibt im Payment-Service kein Stripe-Java-SDK. API-Version und Payloads sind noch mit dem realen Testkonto zu prüfen.

## Preis und Verteilung

`POOL_2026_12_20` entspricht intern V19. Der Gast zahlt das gewählte Trinkgeld. Einmalig fallen 45 Cent plus der kaufmännisch auf Cent gerundete variable Anteil an. Die bisherige Stripe-Kostenschätzung bleibt für den Abgleich separat. Die enthaltene USt wird im Modell mit 19/119 extrahiert. Steuerliche Abnahme offen.

| Personen | Satz | Gebühr bei 3 € | Empfänger gesamt |
|---|---:|---:|---:|
| 1–3 | 5 % | 0,60 € | 2,40 € |
| 4 | 6 % | 0,63 € | 2,37 € |
| 5 | 7 % | 0,66 € | 2,34 € |
| 6 | 8 % | 0,69 € | 2,31 € |
| 7 | 9 % | 0,72 € | 2,28 € |
| 8 | 10 % | 0,75 € | 2,25 € |

Der User-Service liefert die Mitgliedschafts-ID. Der aktuelle Aktivstatus und ein positives Gewicht dienen als Teilnahmeannahme. Admins ohne Anteil zählen nicht. Mehr als acht Personen, fehlende IDs, doppelte Empfänger oder weniger als ein Cent Netto pro Anteil sperren den Checkout. Der Mindestbetrag beträgt 2 €. Die bestehenden technischen Obergrenzen bleiben erhalten.

Die Verteilung nutzt zweimal das größte Restverfahren, zuerst nach Gewicht, dann proportional zu den Bruttocents. Bei Gleichstand entscheidet die Mitgliedschafts-ID. Im lokalen Regressionsfall mit 25,63 € und angenommenen Gewichten 25/25/50 ergeben sich 641/641/1281 Cent brutto, 43/43/87 Cent Gebühr und 598/598/1194 Cent netto. Die ursprünglichen historischen Gewichte sind im Konzept nicht angegeben.

## Ablauf und Speicherung

1. Die bestehenden Routen bleiben erhalten. Für Einzelprofile gilt `/payment-service/tips/{userId}`, für Teams `/payment-service/tips/pools/{poolId}`. Der Gast ruft `GET …/quote?amountMinor=300&feeCovered=false` auf. Die Antwort ergänzt `quoteId`, `tariffVersion`, `participantCount`, `poolVersion` und `expiresAt`. Die Gültigkeit von 15 Minuten ist eine Implementierungsentscheidung.
2. Bei `POST …/checkout` sendet das Webfrontend die Quote-ID als `idempotencyKey` und die erwarteten Summen. Der Server vergleicht den aktuellen Stand unter Datenbanksperre. Bei `QUOTE_CHANGED` lädt die Oberfläche die Übersicht erneut. Der Snapshot der Transaktion bleibt nach Ablauf der Quote erhalten.
3. Der Checkout erlaubt nur `card` im Plattformkontext. Die Metadaten von Session und PaymentIntent enthalten `tip_id` und `quote_id`. Für die bestehende Abstimmung bleiben `gratilo_<Transaktions-ID>` und `pool-transfer-<Allokations-ID>` erhalten. Kein Empfängerkonto-Header, keine Destination, keine Application Fee und kein `on_behalf_of`.
4. `POST /payment-service/webhooks/stripe` prüft die Signatur. Testereignisse mit SCT-Quote in den Metadaten landen anhand ihrer ID in `sct_events`. Der Worker lädt das Ereignis bei Stripe nach. Fehler führen zu Wiederholungen mit wachsendem Abstand von einer bis 64 Minuten. Ereignisse ohne diese Metadaten laufen weiter über die bisherigen Handler.
5. Die vorhandenen Transferzeilen dienen als dauerhafte Arbeitsliste. Der Worker prüft Empfänger, Charge, verfügbare oder vorgemerkte Mittel und bestehende Transfers. Er nutzt `source_transaction`. Die bestehenden Refund-, Reversal-, Dispute- und Auditpfade werden weiterverwendet. Eine Sperre führt zu keiner Neuverteilung.

Liquibase `021_sct.sql` ergänzt die Quote- und Ereignistabellen und erweitert den Änderungsschutz für Preissnapshots auf V17–19. Abgelaufene Quotes werden stündlich bereinigt. Es gibt keine rückwirkende Neuberechnung.

## Lokaler Start und Rücknahme

Die lokale Infrastruktur beschreibt die [README](../README.adoc). Eine getrennte Testdatenbank und die zugehörigen Testkonten verwenden. Zuerst den User-Service mit der neuen Mitgliedschafts-ID bereitstellen. Plattform-Testschlüssel, Webhook-Secret und gemeinsamen internen Schlüssel über die lokale Secret-Konfiguration setzen. Den Testzugang für den Empfänger bzw. Poolinhaber freischalten.

| Variable | Einstellung für den Test |
|---|---|
| `PAYMENTS_ENABLED`, `GRATILO_NEW_PRICING_ENABLED`, `GRATILO_SCT_WEB_ENABLED` | Im Payment-Service jeweils `true` |
| `FEATURE_TIP_POOLS_ENABLED` | Für Pools in beiden Services `true` |
| `VITE_PAYMENTS_ENABLED` | Beim Start des Webfrontends `true` |
| `STRIPE_SANDBOX_PAYOUTS` | `true` belassen |

In getrennten Terminals starten.

```bash
./gradlew :backend:user-service:run
./gradlew :backend:payment-service:run
cd frontend && npm run dev
```

Zur Rücknahme zuerst neue Checkouts über `GRATILO_NEW_PRICING_ENABLED=false` stoppen. Webhooks und Worker weiterlaufen lassen. Offene Sessions, Reservierungen, Transfers, Rückabwicklungen und fehlgeschlagene Ereignisse abstimmen. Erst dann SCT-Web deaktivieren. Bei erneut aktivierter alter Preisfreigabe wäre der bisherige Direct-Pfad wieder verfügbar. Historische Daten und Migrationen erhalten.

## Tests und verbleibende Freigaben

```bash
./gradlew :backend:payment-service:test :backend:user-service:test
cd frontend && npm test && npx tsc -b
```

Testlauf am 27.12.2026 mit Java 21 und temporärem PostgreSQL 16.16. Alle 341 Payment-Tests, 101 User-Service-Tests und 194 Frontend-Tests bestanden. Keine übersprungenen Backend-Tests. Der TypeScript-Build war erfolgreich. Die finalen Gradle-Läufe erfolgten auf einer lokalen Kopie der Quell- und Builddateien im Linux-Dateisystem.

Die Datenbanktests benötigen explizit isolierte Wegwerfdatenbanken auf Loopback-Port 55441. Sie löschen ihre Testschemas. Die Variablen `AUDIT_TEST_JDBC_URL`, `POOL_PAYMENT_TEST_JDBC_URL` und `POOL_USER_TEST_JDBC_URL` verweisen jeweils auf `audit_test`, `payment_dissolution_test` und `user_dissolution_test`. Ohne diese Variablen überspringt Gradle die betreffenden Tests.

- **Lokal geprüft** wurden die Tarifstufen 1–8 für 2/3/5/25,63 €, Rundung, ungültige Größen, Snapshot-Lesen, Mitgliedswechsel, abgelaufene und manipulierte Quotes, Event-Deduplizierung, Capture-Prüfung, Checkout-Payloads beider Ziele und die Gastanzeige. Stripe-Aufrufe wurden simuliert.
- **Noch offen im Webpfad** sind die vertragliche Teilnahme- und Rollenprüfung, die Behandlung eines Teamwechsels nach Öffnen einer bereits erstellten Stripe-Session und die automatische Klärung ungewisser Session-Anlagen nach einem Timeout. Die Quote wird bei Session-Erstellung geprüft. Bereits geöffnete Sessions werden bei Teamänderung nicht automatisch geschlossen. Android wurde nicht auf V19 umgestellt.
- **Betrieb und Geldfluss** benötigen echte Sandbox-Tests für Karten und Wallets, KYC-Sperren, Teil- und Vollrefund, Reversal, Dispute, Timeout und Bankauszahlung. Ein eigener Refund-Auslöser, ein vollständiges unveränderliches Geldjournal, täglicher Bankabgleich und Alarmierung für dauerhaft fehlerhafte Ereignisse stehen aus. Die Preisrechnung des Konzepts ist kein Istkostenbericht.
- **Freigaben G1–G8** bleiben offen. Arbeitnehmermodell, Einzel und Pool, Vertragsstand, UG, Haftung, Capabilities, Preise, Auszahlungstakt und Wirtschaftlichkeit brauchen Nachweise. Terminal und PayPal bleiben separate Optionen. Kein Deployment, keine Kontoeinrichtung und keine Livefreigabe.

## ECS-Release

Im GitHub-Workflow „Gratilo Release & Deploy Production“ auf `main` die drei Eingaben `stripe_test_mode`, `new_pricing_enabled` und `sct_web_enabled` aktivieren. `stripe_test_payouts_enabled` bleibt aus. Die Schalter gelten pro Release und müssen bei Folge-Releases erneut gesetzt werden. GitHub verlangt vor dem Rollout die persönliche Freigabe für `production`.

### Sicherheitsprüfungen im Release vom 27.12.2026

Der Release aktualisiert DOMPurify, Nginx, BusyBox, Micrometer und Grafana. Für HS256 verwendet der User-Service die bereits eingesetzte Nimbus-Bibliothek. Signatur, Benutzer-ID, E-Mail, Aussteller und Laufzeit sind im Test erfasst.

[Grafana 12.4.18](https://github.com/grafana/grafana/blob/v12.4.18/go.mod) referenziert Tempo als Go-Pseudoversion `v1.5.1-0.20260427112133-525d1bab07e0`. Trivy vergleicht sie mit den 2.x-Release-Tags. Für zwei Meldungen ist der Fix im eingebundenen Commit nachweisbar. Die GitHub-Vergleiche ergaben jeweils `ahead` und `behind_by=0`.

- [GO-2026-5528](https://vuln.go.dev/ID/GO-2026-5528) und [Vergleich ab dem Fix 650eb198](https://github.com/grafana/tempo/compare/650eb1985a0776789c8564122990f588a742356f...525d1bab07e0)
- [GO-2026-5359](https://vuln.go.dev/ID/GO-2026-5359) und [Vergleich ab dem Fix bb8ca663](https://github.com/grafana/tempo/compare/bb8ca663db34a0980c9758b40d918fda3b4dbec3...525d1bab07e0)

Die [Trivy-Regeln](../deployment/grafana-tempo.trivyignore.yaml) gelten nur im Grafana-Scan für diese beiden IDs, den Binärpfad und die exakte Paketversion. Sie laufen am 01.03.2027 ab. Bei einem Versionswechsel die Nachweise erneut prüfen.

### Release nur für die App

Für die SCT-Einführung ist `app_only=true` vorgesehen. Die Option veröffentlicht Frontend, User-Service und Payment-Service mit identischen Prüfungen auf unveränderliche Tags und gemeinsame Build-Herkunft. Der Produktionsreview bleibt erforderlich. Die separate Grafana-Infrastruktur ist noch nicht eingerichtet. Das Grafana-Image wird weiterhin gebaut, geprüft und lokal im Runner getestet. Bei diesem Release gibt es dafür keinen ECR-Tag und kein Grafana-Update. Ein Grafana-Retry für diese Version ist deshalb nicht möglich. Der vollständige Vier-Image-Release bleibt Standard.
