# DEC-20270101-02 — Combo price and notification language

Requested by the Product Owner on 1 January 2027. Waiting for review. It adds to DEC-20270101-01 and DEC-20261226-01. No backend rule, API or migration changes.

**Combo price.** The price a customer reads on a combo card, in the combo detail and in related combos equals what the cart adds for one combo put into an empty cart.

- Every product can be added and the combo has an offer: the offer price. Product promotions do not apply to these units.
- Every product can be added and there is no offer: the sum of the product prices, with product promotions.
- Some products are sold out: the sum of the products that can be added, with their product promotions and without the combo offer. Label: “Price of available products” / “Giá các sản phẩm còn hàng”.
- Nothing can be added: no total, “Combo out of stock” / “Combo đã hết hàng”.
- The price before discount is shown only when it is higher than the price the cart gives.
- The Store home omits a combo product that is no longer sold, and does not say so. When a combo has an offer, all products shown are available, but the sum of their selling prices differs from the `referencePrice` of the offer, the client cannot know whether the cart gives the offer. Then it shows “See the price in your cart” / “Xem giá trong giỏ hàng” and no amount.

**Notification language.** On customer pages every text of the bell and its panel follows EN | VI.

- The server keeps English `title` and `message`. In Vietnamese the client writes them from `type` and `entityId` for ORDER_CREATED, ORDER_PREPARING, ORDER_READY, ORDER_COMPLETED, ORDER_CANCELLED, PAYMENT_REQUIRED and ORDER_PAYMENT_SUCCEEDED.
- In English, for an unknown type, and when there is no order number, the server text is shown as it is.
- Relative times and dates follow the language. Staff pages stay English.
