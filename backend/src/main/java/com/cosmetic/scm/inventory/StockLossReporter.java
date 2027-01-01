package com.cosmetic.scm.inventory;

/** 在盘点事务内登记盘亏偏差，返回用于关联库存作业单的偏差 ID。 */
public interface StockLossReporter {
    Long reportStockLoss(String docNo, String warehouseName, String description);
}
