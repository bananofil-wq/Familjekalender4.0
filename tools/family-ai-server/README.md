# Familje-AI – lokal och valfri avancerad språkassistent

## Appen

- Inställningar → Familje-AI.
- Skanna schema eller inbjudan: fotografera eller välj en befintlig bild. ML Kit läser text lokalt. Utkast med tydliga datum inklusive årtal kan öppnas i det vanliga aktivitetsformuläret. Kontrollera alltid datum, tider, person och innehåll. Bilder skickas inte till språkservern.
- AI-insikter i widgeten är avstängda som standard, aktiveras per familj och enhetsmedlem och visar generella tips från sparade kalenderaktiviteter. Alla befintliga widgetteman behålls.
- Veckomenyn kan skapa en inköpsförhandsgranskning. Markera bara de varor som behövs och godkänn innan listan ändras.
- Den lokala assistenten är regelbaserad och kräver ingen separat modellavgift.

## Valfri extern språkmodell

Appen innehåller en klient för en egen HTTPS-server. Servern medföljer som referensimplementation i denna katalog, men är inte driftsatt automatiskt. Ingen API-nyckel finns i Android-koden. Det krävs en egen server, en API-nyckel till OpenAI och ett separat, slumpmässigt åtkomsttoken. En ChatGPT-prenumeration innebär inte automatiskt att API-anrop ingår.

### Kör servern

Node.js 22 eller senare. Ställ in följande miljövariabler i serverns hemlighetskonfiguration (inte i GitHub, inte i APK-filen):

- OPENAI_API_KEY: serverns egen OpenAI API-nyckel.
- FAMILY_AI_ACCESS_TOKEN: minst 32 slumpmässiga tecken, separat från leverantörens nyckel.
- OPENAI_MODEL: valfri tillgänglig modell. Standard är gpt-5.4-mini.
- FAMILY_AI_MAX_PER_DAY: standard 30. Begränsningen är processlokal, räknas per UTC-dygn och återställs vid omstart. Konfigurera även kostnadsövervakning och användningsbegränsningar hos leverantören.
- PORT: standard 8787; HOST: standard 127.0.0.1.

Starta med `node tools/family-ai-server/server.mjs` bakom en autentiserad och korrekt TLS-konfigurerad reverse proxy som exponerar endast POST /ask. Sätt ytterligare hastighets- och storleksbegränsningar på proxyn. Aktivera inte loggning av frågetext eller Authorization-header. Låt inte den okrypterade interna HTTP-porten exponeras offentligt.

I appen: Familje-AI → Avancerad språkassistent → Anslut egen AI-server. Ange den egna HTTPS-adressen som slutar på /ask samt serverns separata åtkomsttoken. Granska exakt vilken text som skickas. Lokal kalenderöversikt läggs bara till efter aktivt val. Ingen privat påminnelse, foto eller full kalender överförs automatiskt. Adress, token och text hålls i dialogens tillfälliga tillstånd. Servern begär store=false från OpenAI, men detta är inte en garanti för att leverantören aldrig behåller uppgifter.

Modellen kan inte skriva till kalendern, databasen eller inköpslistan. Svaren är endast textförslag.

## Tester

`node --test tools/family-ai-server/server.test.mjs` testar servern med en simulerad modell, utan API-nyckel eller kostnad. Androids enhetstester och APK-kompilering körs av GitHub Actions. Kameran, widgeten och Androids notisleverans behöver dessutom verifieras på fysiska enheter.
