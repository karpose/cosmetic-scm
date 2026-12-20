package com.cosmetic.scm.dashboard;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.cosmetic.scm.domain.Role;

/**
 * 总览待办的扩展点：模块在自己的包里实现此接口并注册为 Spring Bean（例子见 {@code storage.StorageTodoProvider}、
 * {@code transport.TransportTodoProvider}），即可提供总览待办和提醒岗位，无需修改 DashboardService 和 TodoRouting。
 * 多个实现按 {@code @Order} 排在总览列表里。只读，不写数据；用分组或专门的查询，禁止用 findAll 读取整张表。
 * 所有内部岗位都能看总览，待办文字不能含金额。实现只注入本模块的服务或仓库，不注入 DashboardService、NotifyService（会循环依赖）。
 */
public interface TodoProvider {

    /** 当前的待办，全部返回（总览页面自己截断显示）。 */
    List<DashboardService.Todo> todos();

    /** 本模块产生的待办类型及各自的处理岗位；{@link #todos()} 里出现的类型都要在这里声明，否则不进个人邮件。 */
    Map<String, Set<Role>> routes();
}
