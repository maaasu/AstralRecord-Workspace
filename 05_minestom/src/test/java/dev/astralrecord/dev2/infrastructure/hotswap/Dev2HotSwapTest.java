package dev.astralrecord.dev2.infrastructure.hotswap;

import static org.junit.Assert.*;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.*;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.jar.*;
import javax.tools.ToolProvider;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class Dev2HotSwapTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    // 接続は値の照会にだけ使用し、操作の受付を JVM 本人の stdin に限定する。
    private static final String MAIN = """
        package dev.astralrecord.dev2.feature.fixture;
        import dev.astralrecord.dev2.infrastructure.hotswap.Dev2HotSwap;
        import java.io.*;
        import java.net.*;
        import java.nio.file.*;
        import java.util.*;
        public class FixtureMain {
            public static void main(String[] args) throws Exception {
                try (var server = new ServerSocket(0,1,InetAddress.getLoopbackAddress())) {
                    System.out.println(server.getLocalPort());
                    var serving = Thread.ofVirtual().start(() -> {
                        try (var conn = server.accept();
                             var input = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                             var output = new PrintWriter(conn.getOutputStream(),true)) {
                            while (input.readLine()!=null) output.println(ProcessHandle.current().pid()+":"+FixtureValue.value());
                        } catch (IOException ignored) {}
                    });
                    var in = new BufferedReader(new InputStreamReader(System.in));
                    String line;
                    while ((line=in.readLine())!=null && !line.equals("stop")) {
                        Dev2HotSwap.apply(Path.of("."),UUID.fromString(line));
                        System.out.println("done");
                    }
                }
            }
        }
        """;

    @Test(timeout=90000) public void keepsOneConnectionWhileApplyingOnlyLoadedMethodBodies() throws Exception {
        Path root=temp.getRoot().toPath();
        Path lang=Files.createDirectories(root.resolve("config/lang")).resolve("ja.json");
        Files.writeString(lang,"{}");
        Files.createDirectory(root.resolve(".minestom-hotswap"));
        Path old=jar(root,"old","old","",false);
        Path replacement=jar(root,"updated","updated","",false);
        Path structural=jar(root,"structural","wrong","int extra;",false);
        Path cold=jar(root,"cold","updated","",false);
        Path changedAgent=jar(root,"agent-change","updated","",false);
        Path resources=jar(root,"resource","wrong","",true);
        Path disk=root.resolve("server.jar"), boot=root.resolve("running.jar");
        Files.copy(old,disk); Files.copy(old,boot);
        String executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        // 削除保留の警告など日本語の標準エラーを UTF-8 で読めるよう、子 JVM の出力文字コードを固定する。
        Process child=new ProcessBuilder(executable,"-Dstdout.encoding=UTF-8","-Dstderr.encoding=UTF-8",
                "-javaagent:"+boot,"-jar",boot.toString())
                .directory(root.toFile()).redirectError(root.resolve("process-errors.log").toFile()).start();
        try (var control=new PrintWriter(child.getOutputStream(),true);
             var console=child.inputReader(StandardCharsets.UTF_8)) {
            String port=console.readLine();
            if (port==null) fail("子 JVM が起動しませんでした。\n"+Files.readString(root.resolve("process-errors.log")));
            try (var socket=new Socket(InetAddress.getLoopbackAddress(),Integer.parseInt(port));
                 var output=new PrintWriter(socket.getOutputStream(),true);
                 var input=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.UTF_8))) {
                socket.setSoTimeout(10000);
                expectValue(output,input,child.pid(),"old");
                assertEquals("UNCHANGED",request(root,old,control,console));
                assertEquals("APPLIED",request(root,replacement,control,console));
                expectValue(output,input,child.pid(),"updated");
                assertEquals(-1L,Files.mismatch(replacement,disk));
                assertEquals("REJECTED",request(root,structural,control,console));
                assertEquals("REJECTED",request(root,resources,control,console));
                assertEquals("REJECTED",request(root,cold,control,console));
                assertEquals("REJECTED",request(root,changedAgent,control,console));
                expectValue(output,input,child.pid(),"updated");
                if (System.getProperty("os.name").startsWith("Windows")) {
                    expectRollbackWithLockedJar(root,disk,old,replacement,control,console,output,input,child.pid());
                }
                Files.copy(structural,disk,StandardCopyOption.REPLACE_EXISTING);
                assertEquals("REJECTED",request(root,old,control,console));
                assertEquals(-1L,Files.mismatch(structural,disk));
                Files.copy(replacement,disk,StandardCopyOption.REPLACE_EXISTING);
                Files.writeString(lang,"changed");
                assertEquals("REJECTED",request(root,old,control,console));
                Files.writeString(lang,"{}");
                expectValue(output,input,child.pid(),"updated");
                assertEquals(-1L,Files.mismatch(replacement,disk));
                // seed の JAR に戻す方向も、同じ接続・PID のまま動作する。
                assertEquals("APPLIED",request(root,old,control,console));
                expectValue(output,input,child.pid(),"old");
                assertEquals(-1L,Files.mismatch(old,disk));
                control.println("stop");
            }
            assertTrue(child.waitFor(10,TimeUnit.SECONDS));
            assertEquals(0,child.exitValue());
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    private static void expectValue(PrintWriter output,BufferedReader input,long pid,String value) throws IOException {
        output.println("value"); assertEquals(pid+":"+value,input.readLine());
    }

    private static void expectRollbackWithLockedJar(Path root,Path disk,Path old,Path replacement,
            PrintWriter control,BufferedReader console,PrintWriter output,BufferedReader input,long pid) throws Exception {
        // FileShare.Read は配布 JAR の読み取りを許可し、置換に必要な削除の共有を拒否する。
        ProcessBuilder locker=new ProcessBuilder("powershell.exe","-NoProfile","-NonInteractive","-Command","""
                $ErrorActionPreference = 'Stop'
                [Console]::OutputEncoding = [Text.Encoding]::UTF8
                $file = [IO.File]::Open($env:ASTRAL_TEST_LOCKED_JAR, 'Open', 'Read', 'Read')
                try {
                    [IO.File]::WriteAllText($env:ASTRAL_TEST_LOCK_READY, 'ready')
                    [void][Console]::ReadLine()
                } finally {
                    $file.Dispose()
                }
                """);
        Path ready=root.resolve("jar-lock-ready");
        Path log=root.resolve("jar-lock.log");
        locker.environment().put("ASTRAL_TEST_LOCKED_JAR",disk.toAbsolutePath().toString());
        locker.environment().put("ASTRAL_TEST_LOCK_READY",ready.toAbsolutePath().toString());
        Process locking=locker.redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try (var release=locking.getOutputStream()) {
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
            while (!Files.exists(ready) && System.nanoTime()<deadline && !locking.waitFor(25,TimeUnit.MILLISECONDS)) {
                // PowerShell がファイルを開き終えるまで更新操作を開始しない。
            }
            if (!Files.exists(ready) || !locking.isAlive()) {
                fail("配布 JAR のロックを取得できませんでした。\n"+Files.readString(log));
            }
            assertEquals(-1L,Files.mismatch(replacement,disk));
            JsonObject result=requestResult(root,old,control,console);
            assertEquals("REJECTED",result.get("status").getAsString());
            String reason=result.get("message").getAsString();
            assertTrue(reason,reason.contains(".dev2-next-") && reason.contains("server.jar"));
            expectValue(output,input,pid,"updated");
            assertEquals(-1L,Files.mismatch(replacement,disk));
        } finally {
            try {
                if (!locking.waitFor(5,TimeUnit.SECONDS)) {
                    locking.destroyForcibly();
                    assertTrue("配布 JAR をロックするプロセスが終了しませんでした。",locking.waitFor(5,TimeUnit.SECONDS));
                }
            } finally {
                if (locking.isAlive()) locking.destroyForcibly();
            }
        }
    }

    private static String request(Path root,Path jar,PrintWriter control,BufferedReader console) throws IOException {
        return requestResult(root,jar,control,console).get("status").getAsString();
    }

    private static JsonObject requestResult(Path root,Path jar,PrintWriter control,BufferedReader console) throws IOException {
        UUID id=UUID.randomUUID();
        Path work=Files.createDirectory(root.resolve(".minestom-hotswap").resolve(id.toString()));
        Files.copy(jar,work.resolve("candidate.jar"));
        control.println(id);
        assertEquals("done",console.readLine());
        JsonObject result=JsonParser.parseString(Files.readString(work.resolve("result.json"))).getAsJsonObject();
        assertEquals(id.toString(),result.get("operationId").getAsString());
        System.out.println("ホットスワップ試験: "+result.get("status").getAsString()+" "+result.get("message").getAsString());
        if (jar.getFileName().toString().equals("agent-change.jar"))
            assertEquals("更新機構自身は通常配布してください。",result.get("message").getAsString());
        return result;
    }

    private static Path jar(Path root,String label,String value,String fields,boolean resourceChange) throws Exception {
        Path folder=Files.createDirectory(root.resolve(label));
        Path name=folder.resolve("FixtureValue.java"), main=folder.resolve("FixtureMain.java");
        Files.writeString(name,"package dev.astralrecord.dev2.feature.fixture; public class FixtureValue { "+fields+
                " public static String value(){ return \""+value+"\"; } }");
        Files.writeString(main,MAIN);
        Path idle=folder.resolve("FixtureIdle.java");
        Files.writeString(idle,"package dev.astralrecord.dev2.feature.fixture; public class FixtureIdle { public String text(){return \""+
                (label.equals("cold")?"unused modified":"unused")+"\";}}");
        Path classes=Path.of(Dev2HotSwap.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        int compiled=ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","25","-cp",classes.toString(),
                "-d",folder.toString(),main.toString(),name.toString(),idle.toString());
        assertEquals(0,compiled);
        Manifest manifest=new Manifest();
        var attr=manifest.getMainAttributes();
        attr.putValue("Manifest-Version","1.0"); attr.putValue("Main-Class","dev.astralrecord.dev2.feature.fixture.FixtureMain");
        attr.putValue("Premain-Class","dev.astralrecord.dev2.infrastructure.hotswap.Dev2HotSwap"); attr.putValue("Can-Redefine-Classes","true");
        attr.putValue("Class-Path",Gson.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm());
        String prefix="dev/astralrecord/dev2/feature/fixture/";
        String enginePrefix="dev/astralrecord/dev2/infrastructure/hotswap/";
        Path jar=root.resolve(label+".jar");
        try(var out=new JarOutputStream(Files.newOutputStream(jar),manifest);
            var engines=Files.newDirectoryStream(classes.resolve(enginePrefix),"Dev2HotSwap*.class")){
            for (Path engine : engines) {
                byte[] bytes = Files.readAllBytes(engine);
                if (label.equals("agent-change") && engine.getFileName().toString().equals("Dev2HotSwap.class")) {
                    var classFile = java.lang.classfile.ClassFile.of();
                    bytes = classFile.transformClass(classFile.parse(bytes), (builder, element) -> {
                        if (element instanceof java.lang.classfile.attribute.SourceFileAttribute)
                            builder.with(java.lang.classfile.attribute.SourceFileAttribute.of("Dev2AgentFixture.java"));
                        else builder.with(element);
                    });
                }
                add(out,enginePrefix+engine.getFileName(),bytes);
            }
            for(String file:List.of("FixtureMain.class","FixtureValue.class","FixtureIdle.class")) add(out,prefix+file,Files.readAllBytes(folder.resolve(prefix+file)));
            add(out,"config.json",(resourceChange?"changed":"baseline").getBytes(StandardCharsets.UTF_8));
        }
        return jar;
    }

    private static void add(JarOutputStream out,String name,byte[] content) throws IOException {
        JarEntry entry=new JarEntry(name); entry.setTime(0);
        out.putNextEntry(entry); out.write(content); out.closeEntry();
    }
}
