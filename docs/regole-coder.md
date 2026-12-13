# Regole per il Coder (Muse) – AlwaysMu

Valgono per ogni issue o PR di Muse. Architect, QA e Reviewer sono Claude.
Le regole di AGENTS.md valgono anche qui; se c'è un contrasto, vale questo file.

## Cosa fare
1. Realizza solo le voci dell'issue, seguendo la colonna «Cosa fare» **alla lettera**.
   Se due voci si contraddicono, vale quella con il numero più alto.
2. Se una voce è impossibile o sbagliata, **fermati** e scrivilo nella PR. Niente deviazioni,
   nemmeno dichiarate: decide Lorenzo.
3. Una PR per lotto (3–5 voci), dal branch `muse/lotto-N` indicato nell'issue verso `main_claude` (il branch si cancella al merge).
   Mai push su `main` o `main_claude`, mai merge, mai release.

## Cosa non toccare
- L'Excel del Piano e «Cose da fare»: non si aggiornano e «Fatta» non si segna. «Fatta» arriva
  solo dopo la prova sul Pixel 9a.
- AGENTS.md: resta sotto le 200 righe, senza dettagli per voce (quelli vanno nel commit o in docs/).

## Come scrivere il codice
- `MusicWatchdogService.kt` e `MainActivity.kt` non devono crescere: la logica nuova va in classi
  a parte, pure e testate, e il servizio le chiama.
- Nessun file nuovo oltre le 800 righe.
- Testi dell'interfaccia in `strings.xml`, secondo le regole di scrittura della voce 61.

## Test
- Test JVM sul comportamento per ogni regola nuova.
- Niente test Python che cercano stringhe nel sorgente. Python solo per manifest e release.
- La CI della PR deve essere verde prima di chiedere la revisione.

## Commit e PR
- Titolo del commit: `#N°: cosa cambia`, senza titoli ripetuti.
- Descrizione della PR, una riga per voce: cosa hai fatto, file toccati, test aggiunti,
  cosa provare sul Pixel.

## Correzioni
- Il Reviewer commenta la PR con un voto per voce (soglia 85).
- Correggi solo quello che chiedono i commenti, nella stessa PR.
- Dopo due giri sotto 85 la voce passa a Claude.
