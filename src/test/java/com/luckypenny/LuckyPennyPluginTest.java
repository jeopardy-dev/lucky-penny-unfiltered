package com.luckypenny;

import java.lang.reflect.Field;
import java.util.Collections;
import net.runelite.api.ChatLineBuffer;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.MessageNode;
import net.runelite.api.events.ChatMessage;
import net.runelite.client.callback.ClientThread;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class LuckyPennyPluginTest
{
    // Wording verified against the installed Lucky Penny tracker's pattern.
    private static final String MESSAGE = "<col=ff0000>Ghommal's luck saves a charge on your toxic blowpipe.</col>";
    private Client client;
    private ClientThread thread;
    private ChatLineBuffer buffer;
    private MessageNode original;
    private MessageNode replacement;
    private LuckyPennyPlugin plugin;
    private LuckyPennyConfig config;

    @Before
    public void setUp() throws Exception
    {
        client = mock(Client.class);
        thread = mock(ClientThread.class);
        buffer = mock(ChatLineBuffer.class);
        original = mock(MessageNode.class);
        replacement = mock(MessageNode.class);
        plugin = new LuckyPennyPlugin();
        config = spy(new LuckyPennyConfig() {});
        inject("config", config);
        inject("client", client);
        inject("clientThread", thread);
        when(original.getId()).thenReturn(42);
        when(original.getValue()).thenReturn(MESSAGE);
        when(buffer.getLines()).thenReturn(new MessageNode[]{original});
        when(client.getChatLineMap()).thenReturn(Collections.singletonMap(ChatMessageType.SPAM.getType(), buffer));
        when(client.addChatMessage(any(), anyString(), anyString(), any(), anyBoolean())).thenReturn(replacement);
        plugin.startUp();
    }

    private void inject(String name, Object value) throws Exception
    {
        Field field = LuckyPennyPlugin.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(plugin, value);
    }

    private ChatMessage event(ChatMessageType type)
    {
        return new ChatMessage(original, type, "", MESSAGE, null, 1234);
    }

    private Runnable pending()
    {
        ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);
        verify(thread).invokeLater(callback.capture());
        return callback.getValue();
    }

    @Test
    public void preservesTextAndTimestampAndRemovesDuplicate()
    {
        plugin.onChatMessage(event(ChatMessageType.SPAM));
        verifyNoInteractions(replacement);
        pending().run();
        verify(client).addChatMessage(ChatMessageType.GAMEMESSAGE, "", MESSAGE, null, false);
        verify(replacement).setTimestamp(1234);
        verify(buffer).removeMessageNode(original);
        verify(client).refreshChat();
    }

    @Test
    public void neverDuplicatesNormalMessagesOrPlayerChat()
    {
        for (ChatMessageType type : ChatMessageType.values())
        {
            if (type != ChatMessageType.SPAM)
            {
                plugin.onChatMessage(event(type));
            }
        }
        verifyNoInteractions(thread, client);
    }

    @Test
    public void ignoresUnrelatedSpam()
    {
        ChatMessage event = event(ChatMessageType.SPAM);
        event.setMessage("Your weapon has run out of charges.");
        plugin.onChatMessage(event);
        verifyNoInteractions(thread, client);
    }

    @Test
    public void cancelledWhenDisabledAndReenabled() throws Exception
    {
        plugin.onChatMessage(event(ChatMessageType.SPAM));
        plugin.shutDown();
        plugin.startUp();
        pending().run();
        verifyNoInteractions(client);
    }

    @Test
    public void skipsReusedNodes()
    {
        plugin.onChatMessage(event(ChatMessageType.SPAM));
        when(original.getId()).thenReturn(43);
        pending().run();
        verify(client, never()).addChatMessage(any(), anyString(), anyString(), any(), anyBoolean());
        verify(buffer, never()).removeMessageNode(any());
    }

    @Test
    public void skipsClearedChat()
    {
        plugin.onChatMessage(event(ChatMessageType.SPAM));
        when(buffer.getLines()).thenReturn(new MessageNode[0]);
        pending().run();
        verify(client, never()).addChatMessage(any(), anyString(), anyString(), any(), anyBoolean());
    }

    @Test
    public void togglesAreIndependent()
    {
        String slaughter = "<col=ff0000>Your bracelet of slaughter prevents your slayer count decreasing.</col>";
        String expeditious = "Your expeditious bracelet helps you progress your slayer task faster.";
        assertTrue(plugin.shouldUnfilter(MESSAGE));
        assertFalse(plugin.shouldUnfilter(slaughter));
        assertFalse(plugin.shouldUnfilter(expeditious));

        when(config.showLuckyPenny()).thenReturn(false);
        when(config.showSlaughter()).thenReturn(true);
        assertFalse(plugin.shouldUnfilter(MESSAGE));
        assertTrue(plugin.shouldUnfilter(slaughter));
        assertFalse(plugin.shouldUnfilter(expeditious));

        when(config.showSlaughter()).thenReturn(false);
        when(config.showExpeditious()).thenReturn(true);
        assertFalse(plugin.shouldUnfilter(slaughter));
        assertTrue(plugin.shouldUnfilter(expeditious));
    }

    @Test
    public void ignoresBraceletBreaksChecksAndUnrelatedText()
    {
        when(config.showSlaughter()).thenReturn(true);
        when(config.showExpeditious()).thenReturn(true);
        assertFalse(plugin.shouldUnfilter(null));
        assertFalse(plugin.shouldUnfilter("Your bracelet of slaughter has shattered."));
        assertFalse(plugin.shouldUnfilter("Your expeditious bracelet has shattered."));
        assertFalse(plugin.shouldUnfilter("Your bracelet of slaughter has 20 charges left."));
        assertFalse(plugin.shouldUnfilter("Your expeditious bracelet has 20 charges left."));
        assertFalse(plugin.shouldUnfilter("Someone says: Your expeditious bracelet helps you progress your slayer task faster."));
    }

    @Test
    public void preservesBothBraceletProcsWithoutRepostingEvents()
    {
        when(config.showSlaughter()).thenReturn(true);
        when(config.showExpeditious()).thenReturn(true);
        String[] messages = {
            "<col=ff0000>Your bracelet of slaughter prevents your slayer count decreasing. It has 29 charges left.</col>",
            "Your expeditious bracelet helps you progress your slayer task faster. It has 1 charge left."
        };
        for (String message : messages)
        {
            clearInvocations(thread, client, replacement, buffer);
            when(original.getValue()).thenReturn(message);
            plugin.onChatMessage(new ChatMessage(original, ChatMessageType.SPAM, "", message, null, 1234));
            pending().run();
            verify(client).addChatMessage(ChatMessageType.GAMEMESSAGE, "", message, null, false);
            verify(replacement).setTimestamp(1234);
            verify(buffer).removeMessageNode(original);
            verify(client).refreshChat();
        }
    }

    @Test
    public void braceletOptionsNeverPromotePlayerOrNormalChat()
    {
        when(config.showExpeditious()).thenReturn(true);
        when(config.showSlaughter()).thenReturn(true);
        for (ChatMessageType type : ChatMessageType.values())
        {
            if (type != ChatMessageType.SPAM)
            {
                plugin.onChatMessage(new ChatMessage(original, type, "",
                    "Your expeditious bracelet helps you progress your slayer task faster.", null, 1234));
                plugin.onChatMessage(new ChatMessage(original, type, "",
                    "Your bracelet of slaughter prevents your slayer count decreasing.", null, 1234));
            }
        }
        verifyNoInteractions(thread, client);
    }

    @Test
    public void cancelsPendingMessageWhenOptionTurnedOff()
    {
        plugin.onChatMessage(event(ChatMessageType.SPAM));
        when(config.showLuckyPenny()).thenReturn(false);
        pending().run();
        verifyNoInteractions(client);
    }

    @Test
    public void matchesOnlyPennyChargeSavingText()
    {
        assertTrue(LuckyPennyPlugin.isPennySave(MESSAGE));
        assertTrue(LuckyPennyPlugin.isPennySave("Ghommal's luck saves a charge on your scythe of vitur."));
        assertTrue(LuckyPennyPlugin.isPennySave("GHOMMAL'S LUCK SAVES A CHARGE ON YOUR amulet of blood fury."));
        assertFalse(LuckyPennyPlugin.isPennySave("Ghommal's luck saves a charge on your ."));
        assertFalse(LuckyPennyPlugin.isPennySave(null));
        assertFalse(LuckyPennyPlugin.isPennySave("You consume Ghommal's lucky penny."));
        assertFalse(LuckyPennyPlugin.isPennySave("Your celestial signet saves a charge."));
        assertFalse(LuckyPennyPlugin.isPennySave("Your weapon has 100 charges."));
    }

    @Test
    public void customMessagesAreEmptyByDefault()
    {
        assertEquals("", config.customMessages());
        assertFalse(plugin.shouldUnfilter("You catch a shark."));
    }

    @Test
    public void customMessagesMatchPartOfAMessageIgnoringCaseAndTags()
    {
        when(config.customMessages()).thenReturn("you catch a shark\r\n\n  Your cannon has  \n");
        assertTrue(plugin.shouldUnfilter("<col=ff0000>You catch a <col=0000ff>shark</col>!"));
        assertTrue(plugin.shouldUnfilter("Your\u00A0cannon has run out of ammo!"));
        assertFalse(plugin.shouldUnfilter("You catch a lobster."));
    }

    @Test
    public void customMessagesSupportWildcards()
    {
        String list = "You have * charges left";
        assertTrue(LuckyPennyPlugin.matchesCustom(list, "You have 1,204 charges left in your trident."));
        assertFalse(LuckyPennyPlugin.matchesCustom(list, "You have 1,204 coins."));
        assertFalse(LuckyPennyPlugin.matchesCustom(list, " charges left: You have none."));
        assertTrue(LuckyPennyPlugin.matchesCustom("*shark*", "You catch a shark."));
    }

    @Test
    public void customMessagesTreatPunctuationLiterally()
    {
        assertTrue(LuckyPennyPlugin.matchesCustom("(2/5) [done]", "Progress (2/5) [done]."));
        assertFalse(LuckyPennyPlugin.matchesCustom("sh.rk", "You catch a shark."));
    }

    @Test
    public void blankWildcardOnlyAndCommentLinesMatchNothing()
    {
        for (String list : new String[]{"", "\n \n", "*", " * * ", "# shark", "  #shark"})
        {
            assertFalse(list, LuckyPennyPlugin.matchesCustom(list, "# shark * caught"));
        }
        assertFalse(LuckyPennyPlugin.matchesCustom(null, "You catch a shark."));
        assertFalse(LuckyPennyPlugin.matchesCustom("shark", null));
    }

    @Test
    public void customMessagesAreShownOnceAndNeverPromoteOtherChat()
    {
        String message = "You catch a shark.";
        when(config.customMessages()).thenReturn("catch a shark");
        when(original.getValue()).thenReturn(message);
        for (ChatMessageType type : ChatMessageType.values())
        {
            if (type != ChatMessageType.SPAM)
            {
                plugin.onChatMessage(new ChatMessage(original, type, "", message, null, 1234));
            }
        }
        verifyNoInteractions(thread, client);

        plugin.onChatMessage(new ChatMessage(original, ChatMessageType.SPAM, "", message, null, 1234));
        pending().run();
        verify(client).addChatMessage(ChatMessageType.GAMEMESSAGE, "", message, null, false);
        verify(buffer).removeMessageNode(original);
    }
}
