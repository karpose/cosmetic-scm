package com.cosmetic.scm.notify;

import java.util.List;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.domain.Role;

/**
 * 每天发给外部门户账号的提醒，由所属模块实现。内容只能有本单位的事，不带价格金额和品牌方内部原因。
 * 只走定时任务，管理员手工发送时不发。
 */
public interface PortalReminder {

    /** 发给哪种门户账号。 */
    Role role();

    /** 邮件标题的开头，如“委托生产提醒”。 */
    String subject();

    /** 到哪里处理，如“受托厂门户”。 */
    String portal();

    List<Todo> items(Long partnerId);
}
