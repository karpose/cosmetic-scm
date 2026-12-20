package com.cosmetic.scm.security;

/** 采购和销售分别判断金额权限。 */
public final class PriceAccess {

    public static boolean salesAllowed() {
        return Capability.VIEW_SALES_PRICE.granted();
    }

    private PriceAccess() {
    }

    public static boolean allowed() {
        return Capability.VIEW_PURCHASE_PRICE.granted();
    }
}
