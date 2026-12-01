package vn.edu.fpt.paspm.catalog.product;

import vn.edu.fpt.paspm.common.ApiException;

public final class ProductNameAlreadyExistsException extends ApiException {
    public static final String CODE = "PRODUCT_NAME_ALREADY_EXISTS";

    public ProductNameAlreadyExistsException() {
        super(409, "A product with this normalized name already exists in this Store", CODE);
    }
}
