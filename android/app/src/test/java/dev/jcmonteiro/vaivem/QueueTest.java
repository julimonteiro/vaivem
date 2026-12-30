package dev.jcmonteiro.vaivem;

import static org.junit.Assert.*;

import java.io.File;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class QueueTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void queueSurvivesReopenInOrder() throws Exception {
        Queue q = new Queue(tmp.getRoot());
        String a = q.addText("um");
        File data = q.newData();
        data.createNewFile();
        String b = q.addFile("foto.jpg", data);
        assertTrue(a.matches("[0-9a-f]{32}"));
        Queue again = new Queue(tmp.getRoot());
        assertEquals("um", again.peek().text);
        again.done(a);
        assertEquals("foto.jpg", again.peek().name);
        again.done(b);
        assertNull(again.peek());
        assertFalse(data.exists());
    }

    @Test public void aStuckJobDoesNotHoldTheOthers() throws Exception {
        Queue q = new Queue(tmp.getRoot());
        String a = q.addText("um"), b = q.addText("dois");
        assertEquals(b, q.next(java.util.Set.of(a)).id);
        assertNull(q.next(java.util.Set.of(a, b)));
    }

    @Test public void aFailedJobIsKeptUntilRetriedOrRemoved() throws Exception {
        Queue q = new Queue(tmp.getRoot());
        File data = q.newData();
        data.createNewFile();
        String a = q.addFile("v.mp4", data);
        q.fail(a);
        assertNull(q.peek());
        Queue again = new Queue(tmp.getRoot());
        assertTrue(again.all().get(0).failed);
        assertTrue(data.exists());
        again.retry(a);
        assertEquals(a, again.peek().id);
        again.done(a);
        assertTrue(again.all().isEmpty());
        assertFalse(data.exists());
    }
}
