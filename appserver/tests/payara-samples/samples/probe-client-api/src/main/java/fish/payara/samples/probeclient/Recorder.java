/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 * Copyright (c) 2026 Payara Foundation and/or its affiliates. All rights reserved.
 *
 * The contents of this file are subject to the terms of either the GNU
 * General Public License Version 2 only ("GPL") or the Common Development
 * and Distribution License("CDDL") (collectively, the "License").  You
 * may not use this file except in compliance with the License.  You can
 * obtain a copy of the License at
 * https://github.com/payara/Payara/blob/main/LICENSE.txt
 * See the License for the specific
 * language governing permissions and limitations under the License.
 *
 * When distributing the software, include this License Header Notice in each
 * file and include the License file at legal/OPEN-SOURCE-LICENSE.txt.
 *
 * GPL Classpath Exception:
 * The Payara Foundation designates this particular file as subject to the "Classpath"
 * exception as provided by the Payara Foundation in the GPL Version 2 section of the License
 * file that accompanied this code.
 *
 * Modifications:
 * If applicable, add the following below the License Header, with the fields
 * enclosed by brackets [] replaced by your own identifying information:
 * "Portions Copyright [year] [name of copyright owner]"
 *
 * Contributor(s):
 * If you wish your version of this file to be governed by only the CDDL or
 * only the GPL Version 2, indicate your decision by adding "[Contributor]
 * elects to include this software in this distribution under the [CDDL or GPL
 * Version 2] license."  If you don't indicate a single choice of license, a
 * recipient has the option to distribute your version of this file under
 * either the CDDL, the GPL Version 2 or to extend the choice of license to
 * its licensees as provided above.  However, if you add GPL Version 2 code
 * and therefore, elected the GPL Version 2 license, then the option applies
 * only if the new code is made subject to such option by the copyright
 * holder.
 */
package fish.payara.samples.probeclient;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Records every call made by the listeners and servlets of this WAR, in order, with the thread
 * and the arguments of the call.
 */
public final class Recorder {

    private static final List<Call> CALLS = new CopyOnWriteArrayList<>();
    private static final AtomicLong SEQUENCE = new AtomicLong();

    private Recorder() {
    }

    public static void record(String listener, String probe, Object... arguments) {
        CALLS.add(new Call(SEQUENCE.incrementAndGet(), listener, probe,
                Thread.currentThread().getName(), arguments));
    }

    public static List<Call> calls() {
        return new ArrayList<>(CALLS);
    }

    public static List<Call> calls(String listener, String probe) {
        List<Call> matching = new ArrayList<>();
        for (Call call : CALLS) {
            if (call.listener().equals(listener) && call.probe().equals(probe)) {
                matching.add(call);
            }
        }
        return matching;
    }

    public static void clear() {
        CALLS.clear();
    }

    public static final class Call {

        private final long sequence;
        private final String listener;
        private final String probe;
        private final String thread;
        private final Object[] arguments;

        private Call(long sequence, String listener, String probe, String thread, Object[] arguments) {
            this.sequence = sequence;
            this.listener = listener;
            this.probe = probe;
            this.thread = thread;
            this.arguments = arguments.clone();
        }

        public long sequence() {
            return sequence;
        }

        public String listener() {
            return listener;
        }

        public String probe() {
            return probe;
        }

        public String thread() {
            return thread;
        }

        public int argumentCount() {
            return arguments.length;
        }

        public Object argument(int index) {
            return arguments[index];
        }

        @Override
        public String toString() {
            return sequence + "|" + listener + "|" + probe + "|" + thread + "|" + Arrays.toString(arguments);
        }
    }
}
