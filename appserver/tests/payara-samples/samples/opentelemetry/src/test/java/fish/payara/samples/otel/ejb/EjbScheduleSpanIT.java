/*
 *
 *  DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 *  Copyright (c) 2026 Payara Foundation and/or its affiliates. All rights reserved.
 *
 *  The contents of this file are subject to the terms of either the GNU
 *  General Public License Version 2 only ("GPL") or the Common Development
 *  and Distribution License("CDDL") (collectively, the "License").  You
 *  may not use this file except in compliance with the License.  You can
 *  obtain a copy of the License at
 *  https://github.com/payara/Payara/blob/main/LICENSE.txt
 *  See the License for the specific
 *  language governing permissions and limitations under the License.
 *
 *  When distributing the software, include this License Header Notice in each
 *  file and include the License file at legal/OPEN-SOURCE-LICENSE.txt.
 *
 *  GPL Classpath Exception:
 *  The Payara Foundation designates this particular file as subject to the "Classpath"
 *  exception as provided by the Payara Foundation in the GPL Version 2 section of the License
 *  file that accompanied this code.
 *
 *  Modifications:
 *  If applicable, add the following below the License Header, with the fields
 *  enclosed by brackets [] replaced by your own identifying information:
 *  "Portions Copyright [year] [name of copyright owner]"
 *
 *  Contributor(s):
 *  If you wish your version of this file to be governed by only the CDDL or
 *  only the GPL Version 2, indicate your decision by adding "[Contributor]
 *  elects to include this software in this distribution under the [CDDL or GPL
 *  Version 2] license."  If you don't indicate a single choice of license, a
 *  recipient has the option to distribute your version of this file under
 *  either the CDDL, the GPL Version 2 or to extend the choice of license to
 *  its licensees as provided above.  However, if you add GPL Version 2 code
 *  and therefore, elected the GPL Version 2 license, then the option applies
 *  only if the new code is made subject to such option by the copyright
 *  holder.
 *
 */
package fish.payara.samples.otel.ejb;

import fish.payara.samples.otel.spanname.AbstractSpanNameTest;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import jakarta.inject.Inject;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Timer attributes of automatic timers, and the ERROR status of a redelivered timeout. */
@RunWith(Arquillian.class)
public class EjbScheduleSpanIT extends AbstractSpanNameTest {

    public static class ScheduleConfig extends Conf {
        public ScheduleConfig() {
            super(Map.of());
        }
    }

    @Inject
    ScheduledBean scheduled;

    @Inject
    RedeliveredBean redelivered;

    @Inject
    ThrowingTimerBean throwing;

    @Deployment
    public static WebArchive deployment() {
        return configSource(base(), ScheduleConfig.class).addClasses(ScheduledBean.class, RedeliveredBean.class, ThrowingTimerBean.class);
    }

    @Test
    public void scheduleTimerHasAutomaticAndScheduleAttributes() throws Exception {
        exporter.reset();
        assertThat(scheduled.awaitNextTick()).isTrue();
        List<SpanData> spans = exporter.getSpans();
        SpanData span = spans.stream().filter(s -> s.getName().equals("ScheduledBean.tick")).findFirst()
                .orElseThrow(() -> new AssertionError("no ScheduledBean.tick span in " + spans));
        assertThat(span.getParentSpanContext().isValid()).isFalse();
        assertThat(span.getAttributes().get(AttributeKey.booleanKey("payara.ejb.timer.automatic"))).isTrue();
        assertThat(span.getAttributes().get(AttributeKey.stringKey("payara.ejb.timer.schedule")))
                .isEqualTo("*/2 * * * * * *");
    }

    @Test
    public void redeliveredTimeoutIsMarkedError() throws Exception {
        exporter.reset();
        redelivered.schedule();
        assertThat(redelivered.awaitRedelivered()).isTrue();
        // The second attempt counts the latch down before its commit ends the span: poll until it has been exported.
        List<SpanData> spans = new ArrayList<>();
        long deadline = System.currentTimeMillis() + 10_000;
        while (spans.size() < 2 && System.currentTimeMillis() < deadline) {
            exporter.getSpans().stream().filter(s -> s.getName().equals("RedeliveredBean.timeout")).forEach(spans::add);
        }
        assertThat(spans).hasSizeGreaterThanOrEqualTo(2);
        SpanData first = spans.stream().filter(s -> s.getStatus().getStatusCode() == StatusCode.ERROR)
                .findFirst().orElseThrow(() -> new AssertionError("no ERROR span in " + spans));
        // rolled back without an exception: the status comes from the redelivery alone
        assertThat(first.getEvents()).noneSatisfy(e -> assertThat(e.getName()).isEqualTo("exception"));
        assertThat(spans.stream().filter(s -> s.getStatus().getStatusCode() != StatusCode.ERROR)).isNotEmpty();
    }

    @Test
    public void failingTimeoutRecordsTheExceptionTheBeanThrew() throws Exception {
        exporter.reset();
        throwing.schedule();
        assertThat(throwing.awaitRedelivered()).isTrue();
        List<SpanData> spans = new ArrayList<>();
        long deadline = System.currentTimeMillis() + 10_000;
        while (spans.size() < 2 && System.currentTimeMillis() < deadline) {
            exporter.getSpans().stream().filter(s -> s.getName().equals("ThrowingTimerBean.timeout")).forEach(spans::add);
        }
        SpanData failed = spans.stream().filter(s -> s.getStatus().getStatusCode() == StatusCode.ERROR)
                .findFirst().orElseThrow(() -> new AssertionError("no ERROR span in " + spans));
        // the exception of the bean, not the EJBException the container wraps it in
        assertThat(failed.getEvents()).anySatisfy(e -> {
            assertThat(e.getName()).isEqualTo("exception");
            assertThat(e.getAttributes().get(AttributeKey.stringKey("exception.type")))
                    .isEqualTo(IllegalStateException.class.getName());
            assertThat(e.getAttributes().get(AttributeKey.stringKey("exception.message"))).isEqualTo("timer boom");
        });
    }
}
