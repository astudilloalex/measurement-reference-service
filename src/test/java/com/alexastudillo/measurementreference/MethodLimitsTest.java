package com.alexastudillo.measurementreference;

import com.sun.source.tree.*;
import com.sun.source.util.*;
import java.nio.file.*;
import java.util.*;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MethodLimitsTest {
    @Test void allJavaMethodsStaySmall() throws Exception {
        var compiler=ToolProvider.getSystemJavaCompiler();
        List<String> errors=new ArrayList<>();
        try (var manager=compiler.getStandardFileManager(null,null,null);
             var paths=Files.walk(Path.of("src"))) {
            var files=paths.filter(p->p.toString().matches("src/[^/]+/java/.*[.]java")).toList();
            var task=(JavacTask)compiler.getTask(null,manager,null,null,null,manager.getJavaFileObjectsFromPaths(files));
            var positions=Trees.instance(task).getSourcePositions();
            for (var file:task.parse()) new Audit(file,positions,errors).scan(file,null);
        }
        assertTrue(errors.isEmpty(),errors.toString());
    }

    private static class Audit extends TreeScanner<Void,Void> {
        final CompilationUnitTree file;
        final SourcePositions positions;
        final List<String> errors;
        Audit(CompilationUnitTree file,SourcePositions positions,List<String> errors) {
            this.file=file;
            this.positions=positions;
            this.errors=errors;
        }

        private boolean exceedsLimits(long lines, int complexity, int parameters) {
            return lines > 25 || complexity > 5 || parameters > 4;
        }

        @Override public Void visitMethod(MethodTree method,Void unused) {
            if (method.getBody()==null || method.getReturnType()==null) return null;
            var lines=file.getLineMap();
            var length=lines.getLineNumber(positions.getEndPosition(file,method)-1)
                -lines.getLineNumber(positions.getStartPosition(file,method))+1;
            var count=new Branches();
            count.scan(method.getBody(),null);
            if (exceedsLimits(length, count.complexity, method.getParameters().size()))
                errors.add(file.getSourceFile().getName()+" "+method.getName()+" lines="+length+
                    " complexity="+count.complexity+" parameters="+method.getParameters().size());
            return null;
        }
    }

    private static class Branches extends TreeScanner<Void,Void> {
        int complexity=1;
        @Override public Void scan(Tree tree,Void unused) {
            if (tree!=null) switch (tree.getKind()) {
                case IF, FOR_LOOP, ENHANCED_FOR_LOOP, WHILE_LOOP, DO_WHILE_LOOP, CATCH,
                    CONDITIONAL_AND, CONDITIONAL_OR, CONDITIONAL_EXPRESSION -> complexity++;
                case CASE -> { if (!((CaseTree)tree).getExpressions().isEmpty()) complexity++; }
                default -> { }
            }
            return super.scan(tree,unused);
        }
    }
}
