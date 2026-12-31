# Ovládání dálkovým ovladačem

- Levá lišta: ▲▼ mezi kartami (obsah se přepne po 280 ms zastavení), ▶ nebo OK = do obsahu, Zpět z obsahu = na lištu, Zpět na liště = Domů, pak ukončení. Když se obsah ještě načítá, vstoupí se do něj hned po načtení.
- ▲▼ nikdy nepřejde mezi obsahem a lištou, ◀ z obsahu vede vždy na aktuální kartu (`FocusPane`).
- Zaostřený řádek se nesmí recyklovat ani odebrat bez náhrady: Android by dal fokus liště a další šipky by přepínaly karty. Proto se cílový řádek rozloží synchronně (`reveal`) a při výměně dat fokus podrží seznam (`SimpleAdapter.submit`).
- Seznamy drží zaostřenou položku na pevném místě (`FocusLayoutManager`) a plynule posouvají obsah. Při přepočtu výpisu se fokus vrací podle klíče položky, ne podle pozice (`SimpleAdapter.submit` při shodném obsahu jen překreslí, nic nerozbije fokus).
- Dlouhý OK = možnosti (kanál, zdroj, film). V přehrávači: ▲▼/CH± přepne kanál, ◀▶ posun ±10 s u filmů, OK info lišta / možnosti, Zpět konec.
- Časová osa: ▲▼ kanály, ◀▶ předchozí / další pořad, OK přehrát.
- Klávesnice se neotvírá sama (zachytila by šipky); otevře se stiskem OK na poli. Hledání a zadání zdroje se dá udělat z telefonu (QR + PIN).
- Menu a překryvy mají vlastní posouvání; Zpět je zavře a vrátí fokus.