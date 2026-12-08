# NVict Reader — alles voor de Play Console

Kopieer de teksten hieronder in de Play Console. Lengtes zijn al gecontroleerd tegen de limieten van Google.

## 1. Winkelvermelding (*Groeien > Winkelvermelding > Standaard winkelvermelding*)

**App-naam** (max. 30 tekens)

```
NVict Reader - PDF lezer
```

**Korte beschrijving** (max. 80 tekens)

```
PDF's lezen, formulieren invullen en ondertekenen. Geen advertenties.
```

**Volledige beschrijving** (max. 4000 tekens)

```
NVict Reader is een snelle, overzichtelijke PDF-lezer van NVict Service. Open, lees, vul in en onderteken je PDF's direct op je telefoon of tablet. Zonder account, zonder advertenties en zonder dat je bestanden je toestel verlaten.

PDF'S LEZEN
• Open PDF's via de app, vanuit Bestanden, je mail, de browser of de deelknop
• Knijpzoom, dubbeltikken om te zoomen en passend in breedte
• Meerdere documenten tegelijk open in tabbladen
• Recente bestanden met miniatuur; de app onthoudt op welke pagina je was
• Inhoudsopgave (bladwijzers), klikbare links en documentinfo
• Beveiligde PDF's met wachtwoord openen

ZOEKEN EN SELECTEREN
• Zoek in het hele document, met markeringen en vorige/volgende
• Tekst selecteren en kopiëren zoals je gewend bent: lang indrukken en slepen

FORMULIEREN INVULLEN
• Invulformulieren worden automatisch herkend
• Tekstvelden, vinkjes, keuzerondjes en keuzelijsten zijn gewoon tikbaar
• Ingevulde waarden worden in de echte formuliervelden opgeslagen, dus ook leesbaar in andere PDF-programma's

ONDERTEKENEN EN BEWERKEN
• Teken één keer je handtekening en paraaf en plaats ze daarna met één tik
• Tekst toevoegen met eigen lettergrootte en kleur
• Tekst markeren in de kleur die je wilt
• Ongedaan maken, opslaan, opslaan als of de bewerkte versie direct delen

DELEN, EXPORTEREN EN AFDRUKKEN
• Geselecteerde pagina's exporteren naar een nieuwe PDF (bijvoorbeeld 1-3,5)
• Document delen of een pagina delen als afbeelding
• Afdrukken via de printers van je toestel

PRETTIG IN GEBRUIK
• Licht, donker of automatisch thema
• Optioneel donkere pagina's om 's avonds te lezen

PRIVACY
NVict Reader heeft geen internettoegang en verzamelt geen gegevens. Je PDF's, handtekening en instellingen blijven op je eigen toestel.

NVict Service uit Sluis helpt particulieren en bedrijven met IT. Meer informatie: www.nvict.nl
```

**Afbeeldingen**

| Onderdeel | Bestand / eis |
|---|---|
| App-icoon 512×512 | `distribution/play-icon-512.png` |
| Feature graphic 1024×500 | `distribution/play-store/feature-graphic-1024x500.png` |
| Telefoonscreenshots | minimaal 2, maximaal 8 (zie hieronder) |

**Screenshots maken** (op je eigen telefoon, met de voorbeeld-PDF's, nooit met klantdocumenten):

1. Zet `voorbeeld-brochure.pdf` en `voorbeeld-formulier.pdf` (in deze map) op je telefoon en open ze één keer,
   zodat ze in *Recente bestanden* staan.
2. Maak deze screenshots:
   1. Beginscherm met de recente bestanden
   2. De brochure geopend
   3. Het formulier half ingevuld (een paar velden, een vinkje, een keuze)
   4. Het formulier met je handtekening geplaatst
   5. Zoeken met gemarkeerde resultaten
   6. (optioneel) Hetzelfde in donker thema
3. Upload ze bij *Telefoonscreenshots*. Gewone screenshots van je telefoon voldoen aan de eisen.

**Overige gegevens**

| Veld | Invullen |
|---|---|
| Categorie | App > **Productiviteit** |
| Tags | PDF-lezer, Documenten, Productiviteit |
| E-mailadres | je zakelijke e-mailadres (verplicht, wordt openbaar getoond) |
| Website | `https://www.nvict.nl` |
| Telefoon | optioneel |

## 2. App-inhoud (*Beleid > App-inhoud*)

| Onderdeel | Antwoord |
|---|---|
| Privacybeleid | `https://www.nvict.nl/privacy-nvict-reader.html` (bestand: `distribution/privacy/privacy-nvict-reader.html`) |
| Advertenties | **Nee**, de app bevat geen advertenties |
| App-toegang | **Alle functionaliteit is beschikbaar zonder speciale toegang** |
| Doelgroep en content | Leeftijdsgroep **18 en ouder**; app is niet bedoeld voor kinderen. (Leeftijden onder 13 brengen extra Families-regels mee; die zijn hier niet nodig) |
| Overheidsapp | Nee |
| Financiële functies | Mijn app biedt geen financiële functies |
| Gezondheid | Mijn app heeft geen gezondheidsfuncties |
| Nieuwsapp | Nee |

### Gegevensveiligheid (Data safety)

| Vraag | Antwoord |
|---|---|
| Verzamelt of deelt je app een van de vereiste typen gebruikersgegevens? | **Nee** |

Daarmee is het formulier klaar: de vragen over versleuteling en verwijderen vervallen. Klopt ook technisch: de app
vraagt geen internettoestemming aan (geen `INTERNET` in het manifest), bevat geen analytics- of advertentie-SDK's en
verwerkt alles lokaal. De back-up van Android zelf (Google-account van de gebruiker) telt niet als verzamelen door
de ontwikkelaar.

### Leeftijdsclassificatie (vragenlijst IARC)

- E-mailadres: je zakelijke adres
- Categorie: **Alle andere app-typen** (hulpprogramma, productiviteit)
- Alle vragen over geweld, angst, seksualiteit, taal, drugs, gokken enz.: **Nee**
- Kunnen gebruikers met elkaar communiceren of content delen in de app? **Nee** (delen via de Android-deelknop telt niet)
- Deelt de app de locatie van de gebruiker? **Nee**
- Kunnen gebruikers digitale goederen kopen? **Nee**
- Is het een webbrowser of zoekmachine? **Nee**

Verwachte uitkomst: PEGI 3 / Iedereen.

## 3. Prijs en landen

- **Gratis** (een gratis app kan later niet meer betaald worden)
- Landen: alle landen, of alleen Nederland en België

## 4. Release

- Eerste AAB handmatig uploaden bij *Testen > Interne test* (zie `LEESMIJ.md`, stap 5)
- Release notes staan in `distribution/whatsnew/whatsnew-nl-NL` (max. 500 tekens)
- Bij de aanvraag voor productie: 64-bit native libraries zijn al 16 KB-uitgelijnd en target API is 36, dus
  de technische eisen van Google zijn gedekt
