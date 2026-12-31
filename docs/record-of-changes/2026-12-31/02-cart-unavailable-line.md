# ROC-20261231-002 — Mixed-availability cart reads

F10 cart reads could fail when a line with no price preceded a priced line. CartService now keeps an unknown subtotal through the remaining lines while still adding every discount. This preserves the existing response and checkout rules. No schema, API shape or frontend change.

CartIntegrationTest and its MySQL subclass cover unavailable lines before and after the discounted product and two unavailable lines together. The discount is 4 in all three cases. Before the fix the unavailable-first and two-unavailable cases failed on the null subtotal.

Verification on disposable data: 222 storefront, checkout and cart tests passed. On the unchanged frontend the cart page showed three lines and blocked checkout. Removing one unavailable line kept it blocked. The quick cart showed the remaining two lines. Removing the last unavailable line enabled checkout.
