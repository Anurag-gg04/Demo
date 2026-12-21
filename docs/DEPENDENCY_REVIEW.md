# Dependency review — 6 December 2026

The initial Trivy Maven dependency scan reported 15 HIGH/CRITICAL matches. Jackson, Netty and Tomcat were upgraded within compatible release lines:

| Dependency family | Initial | Updated |
|---|---|---|
| Jackson BOM | 2.21.4 | 2.21.9 |
| Netty | 4.1.135.Final | 4.1.141.Final |
| Tomcat | 10.1.55 | 10.1.62 |

A second scan reports two remaining Spring MVC package-level matches. No ignore file suppresses them. Raw initial and final results are retained with verification evidence.

## Applicability assessment

- **CVE-2026-47884:** The vendor describes an XsltView vulnerability requiring implicit view rendering with a catch-all mapping. VirtualBank has no XsltView, XSLT resolver, template/view controller or such mapping; its application controllers are REST controllers and its interface is static HTML. Assessment: the documented vulnerable path is not used by this application. [Vendor advisory](https://spring.io/security/cve-2026-47884/).
- **CVE-2026-47890:** The vendor describes corruption of Server-Sent Event streams carrying view fragments. VirtualBank has no SSE endpoints, SseEmitter, FragmentsRendering or view-fragment streaming; monitoring uses ordinary JSON fetch requests. Assessment: the documented vulnerable path is not used. [Vendor advisory](https://spring.io/security/cve-2026-47890/).

The vendor rates these issues Medium and Low respectively, while the scanned advisory database labels the package matches Critical. Both classifications are disclosed; the scanner output was not edited.

The public Maven 6.2 line ends at 6.2.19 in the metadata checked during this task. The vendor lists 6.2.20 as enterprise-support-only and 7.0.9 as the public fix. The requested Spring Boot 3.5 stack is retained rather than silently migrating to a different major framework. Using an enterprise patch or approving a Boot 4 migration remains an operator decision.

This is a source/dependency applicability assessment, not independent penetration testing or proof of a vulnerability-free container. The scan covers Maven dependencies, not operating-system packages in every infrastructure image. Reassess if XSLT rendering or SSE view fragments are introduced. Do not represent the result as a zero-alert scan.
