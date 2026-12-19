package dev.ujhhgtg.wekit.features.items.message_tools

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MentionMetadataTest {
    @Test fun mergesOnlyDirectMentionsAndRetainsOtherSourceBytes() {
        val retained = "<alnode><cf>4</cf></alnode><quote><atuserlist>quoted</atuserlist></quote>" +
            "<other a='>'><![CDATA[<atuserlist>untouched</atuserlist>]]></other>"
        val source = "<msgsource><atuserlist><![CDATA[first,second]]></atuserlist>$retained" +
            "<atuserlist>second,third</atuserlist></msgsource>"
        val merged = MentionMetadata.merge(source, listOf("third", "fourth"))
        assertEquals("<msgsource>$retained<atuserlist><![CDATA[first,second,third,fourth]]></atuserlist></msgsource>", merged)
        assertEquals(listOf("first", "second", "third", "fourth"), MentionMetadata.members(merged))
    }

    @Test fun nativeArgumentsPreserveOtherDataAndDeduplicateSourceWithOrdinaryMentions() {
        val original = hashMapOf<String, Any?>("atuserlist" to "<![CDATA[ordinary,already]]>", "similar_paste_seq" to "1,2")
        val prepared = MentionMetadata.arguments("<msgsource><atuserlist>already,source</atuserlist><alnode/></msgsource>",
            original, listOf("selected"))
        assertEquals("<msgsource><alnode/></msgsource>", prepared.source)
        assertEquals("<![CDATA[already,source,ordinary,selected]]>", prepared.values["atuserlist"])
        assertEquals("1,2", prepared.values["similar_paste_seq"])
        assertEquals("<![CDATA[ordinary,already]]>", original["atuserlist"])
    }

    @Test fun handlesEmptySourcesWithoutInventingUnrelatedMetadata() {
        for (source in listOf(null, "", "<msgsource/>", "<msgsource />", "<msgsource></msgsource>")) {
            assertEquals("<msgsource><atuserlist><![CDATA[one]]></atuserlist></msgsource>",
                MentionMetadata.merge(source, listOf("one")))
        }
    }

    @Test fun rejectsInvalidXmlOrIdentifiersBeforeSubmission() {
        for (source in listOf("<msgsource><a></msgsource>", "<msgsource></msgsource junk>",
            "<msgsource></msgsource><msgsource></msgsource>", "<!DOCTYPE x><msgsource/>")) {
            assertThrows(IllegalArgumentException::class.java) { MentionMetadata.merge(source, listOf("one")) }
        }
        assertThrows(IllegalArgumentException::class.java) { MentionMetadata.merge(null, listOf("one]]>")) }
        assertThrows(IllegalArgumentException::class.java) { MentionMetadata.arguments(null, Any(), listOf("one")) }
    }
}
