package com.cosmetic.scm.transport;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(200)
@RequiredArgsConstructor
public class TransportTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "TRANSPORT_NONCONFORM", Set.of(Role.WAREHOUSE, Role.QA, Role.QSO),
            "TRANSPORT_RECORD_MISSING", Set.of(Role.WAREHOUSE, Role.SALES, Role.PRODUCTION, Role.QA));

    private final TransportService transport;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        // 运输条件（检查要点第 20 项）：设了运输条件的成品出库或完工超过期限没登记运输记录、运输不符合且偏差没关
        for (TransportService.TodoRow r : transport.todos()) {
            boolean bad = "NONCONFORM".equals(r.kind());
            todos.add(new Todo(bad ? "TRANSPORT_NONCONFORM" : "TRANSPORT_RECORD_MISSING", bad ? "运输条件不符合" : "运输记录未登记", bad ? "bad" : "warn",
                    r.title(), r.ref(), r.detail(), "/storage-env?tab=transport"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
