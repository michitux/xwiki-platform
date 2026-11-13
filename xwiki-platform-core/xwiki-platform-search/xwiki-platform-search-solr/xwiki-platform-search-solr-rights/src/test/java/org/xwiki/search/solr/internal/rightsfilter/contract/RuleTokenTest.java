/*
 * See the NOTICE file distributed with this work for additional
 * information regarding copyright ownership.
 *
 * This is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as
 * published by the Free Software Foundation; either version 2.1 of
 * the License, or (at your option) any later version.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this software; if not, write to the Free
 * Software Foundation, Inc., 51 Franklin St, Fifth Floor, Boston, MA
 * 02110-1301 USA, or see the FSF site: http://www.fsf.org.
 */
package org.xwiki.search.solr.internal.rightsfilter.contract;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SimplePortableSecurityRule;
import org.xwiki.security.settlement.internal.DefaultSettlement;
import org.xwiki.security.settlement.internal.PrioritizingSettlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Validates {@link RuleToken} and {@link RightsClause}.
 *
 * @version $Id$
 */
class RuleTokenTest
{
    private static final DocumentReference USER = new DocumentReference("xwiki", "XWiki", "User,|");

    private static final DocumentReference GROUP = new DocumentReference("sub", List.of("XWiki", "Sub"), "Group");

    @Test
    void aclRoundTrip()
    {
        SimplePortableSecurityRule rule = new SimplePortableSecurityRule(RuleState.ALLOW, List.of("view", "c|,"),
            Arrays.asList(USER, null), List.of(GROUP));
        RuleToken token = RuleToken.acl("xwiki/A/", 3, rule);
        String encoded = token.encode();

        RuleToken decoded = RuleToken.decode(encoded);
        assertEquals("xwiki/A/", decoded.getEntityKey());
        assertEquals(3, decoded.getSequence());
        assertEquals(RuleToken.TYPE_ACL, decoded.getType());
        assertEquals(encoded, decoded.toString());
        assertEquals(rule, decoded.toRule(EntityKeys::getDocumentReference));
    }

    @Test
    void aclWithoutUsersOrGroups()
    {
        SimplePortableSecurityRule rule = new SimplePortableSecurityRule(RuleState.DENY, Set.of("view"), null, null);

        assertEquals("xwiki/A/B|0|acl|1|D|view||", RuleToken.acl("xwiki/A/B", 0, rule).encode());
        assertEquals(rule, RuleToken.decode("xwiki/A/B|0|acl|1|D|view||").toRule(EntityKeys::getDocumentReference));
    }

    @Test
    void opaqueAndUnknownRules()
    {
        RuleToken opaque = RuleToken.opaque("xwiki/A/B", 1);
        assertEquals("xwiki/A/B|1|opaque|1|", opaque.encode());
        assertNull(RuleToken.decode(opaque.encode()).toRule(EntityKeys::getDocumentReference));
        assertNull(RuleToken.decode("xwiki/A/B|1|other|1|data").toRule(EntityKeys::getDocumentReference));
        assertNull(RuleToken.decode("xwiki/A/B|1|acl|2|A|view||").toRule(EntityKeys::getDocumentReference));
        for (String data : List.of("X|view||", "A|||", "A|view|", "A|view|xwiki/A/||", "A|view||xwiki/")) {
            assertNull(RuleToken.decode("xwiki/A/B|1|acl|1|" + data).toRule(EntityKeys::getDocumentReference), data);
        }
        // A rule without state is opaque.
        assertEquals(RuleToken.TYPE_OPAQUE, RuleToken.acl("xwiki/A/B", 0,
            new SimplePortableSecurityRule(RuleState.UNDETERMINED, Set.of("view"), null, null)).getType());
    }

    @Test
    void invalidTokens()
    {
        for (String invalid : List.of("xwiki/A/B|1|acl|1", "xwiki/A/B|x|acl|1|", "xwiki/A/B|1|acl|x|", "A|1|acl|1|")) {
            assertThrows(IllegalArgumentException.class, () -> RuleToken.decode(invalid), invalid);
        }
    }

    @Test
    void clauseRoundTrip()
    {
        RightsClause clause = new RightsClause("xwiki/XWiki/User", List.of("xwiki/XWiki/B", "xwiki/XWiki/A",
            "xwiki/XWiki/B"), "view:A:D:1:WSD:", RightsFilterContract.SETTLEMENT_PRIORITIZING);
        String encoded = clause.encode();

        assertEquals("{!xwikirights f=1 user=xwiki/XWiki/User groups=xwiki/XWiki/A,xwiki/XWiki/B "
            + "rights=view:A:D:1:WSD: settlement=prioritizing}", encoded);
        RightsClause decoded = RightsClause.decode(parameters(encoded)::get);
        assertEquals("xwiki/XWiki/User", decoded.getUser());
        assertEquals(List.of("xwiki/XWiki/A", "xwiki/XWiki/B"), decoded.getGroups());
        assertEquals("view:A:D:1:WSD:", decoded.getRights());
        assertEquals(RightsFilterContract.SETTLEMENT_PRIORITIZING, decoded.getSettlement());
        assertFalse(RightsClause.isProbe(parameters(encoded)::get));
    }

    @Test
    void guestClause()
    {
        String encoded = new RightsClause(null, List.of(), "view:A:D:1:WSD:", "default").encode();

        assertEquals("{!xwikirights f=1 rights=view:A:D:1:WSD: settlement=default}", encoded);
        RightsClause decoded = RightsClause.decode(parameters(encoded)::get);
        assertNull(decoded.getUser());
        assertTrue(decoded.getGroups().isEmpty());
    }

    @Test
    void probe()
    {
        assertTrue(RightsClause.isProbe(parameters(RightsClause.probe())::get));
        Map<String, String> otherVersion = Map.of("f", "2", "probe", "true");
        assertThrows(IllegalArgumentException.class, () -> RightsClause.isProbe(otherVersion::get));
    }

    @Test
    void invalidClauses()
    {
        for (Map<String, String> invalid : List.of(Map.of("rights", "r", "settlement", "default"),
            Map.of("f", "1", "settlement", "default"), Map.of("f", "1", "rights", "r", "settlement", "other"),
            Map.of("f", "1", "user", "xwiki/A/", "rights", "r", "settlement", "default"),
            Map.of("f", "1", "user", "", "rights", "r", "settlement", "default"))) {
            assertThrows(IllegalArgumentException.class, () -> RightsClause.decode(invalid::get), invalid.toString());
        }
    }

    @Test
    void settlements()
    {
        assertInstanceOf(DefaultSettlement.class, RightsClause.getSettlement("default"));
        assertInstanceOf(PrioritizingSettlement.class, RightsClause.getSettlement("prioritizing"));
        assertNull(RightsClause.getSettlement("other"));
    }

    /**
     * Parses the parameters of a clause the simple way, which is enough since the values don't need quoting.
     */
    private static Map<String, String> parameters(String clause)
    {
        String prefix = "{!" + RightsFilterContract.PARSER + ' ';
        assertTrue(clause.startsWith(prefix) && clause.endsWith("}"), clause);
        Map<String, String> parameters = new java.util.HashMap<>();
        for (String parameter : clause.substring(prefix.length(), clause.length() - 1).split(" ")) {
            String[] nameAndValue = parameter.split("=", 2);
            parameters.put(nameAndValue[0], nameAndValue[1]);
        }
        return parameters;
    }
}
