# DEC-20270101-01 — Two languages on the customer pages

Requested by the Product Owner on 1 January 2027. It amends the English-only rule and the exclusion of a language switch in DEC-20261231-02. The Product Owner accepted the wording on the same day, with two changed sentences.

- Customer pages are in English or Vietnamese. The first visit is English, whatever the browser language is.
- The choice is saved in the browser for guests and customers. It survives sign-in and sign-out and follows in other open tabs. It is not part of the account, the address or any request.
- Staff pages are always English, also when the browser has saved Vietnamese. The sign-in, register, activate and forgot-password pages follow the chosen language for everybody.
- Store data is never translated: names of products, categories, Stores and combos, descriptions, notes and bank data. Industry names and known units are translated. An unknown unit stays as the Store typed it.
- Prices (`32.000 ₫`) and dates (`dd/mm/yyyy`) look the same in both languages. E-mails stay English.
- The client decides by codes, never by shown text.
- Suggestions keep the English `reason` and add `reasonType`, `reasonName`, `reasonCategory` and `reasonCount`. Selection, order, limits, prices and tracking do not change. There is no migration and no new endpoint.
