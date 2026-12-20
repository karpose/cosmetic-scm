package com.cosmetic.scm.architecture.fixtures;

import com.cosmetic.scm.security.CurrentUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@RequestMapping("/api/portal/fixture")
public class FixturePortalController {
    private FixturePortalService service;

    /** 合规：经服务的私有方法调到 portalPartnerId。 */
    @GetMapping("/mine")
    public Object mine() {
        return service.mine();
    }

    /** 违规：查了所有单位的数据。 */
    @GetMapping("/all")
    public Object all() {
        return service.all();
    }

    /** 合规：方法引用。 */
    @PostMapping("/ref")
    public Object byReference() {
        return service.byReference();
    }

    public static class FixturePortalService {
        private CurrentUser currentUser;

        Object mine() {
            return load(partner());
        }

        Object all() {
            return load(null);
        }

        Object byReference() {
            java.util.function.Supplier<Long> s = currentUser::portalPartnerId;
            return load(s.get());
        }

        private Long partner() {
            return currentUser.portalPartnerId();
        }

        private Object load(Long partnerId) {
            return partnerId;
        }
    }
}
