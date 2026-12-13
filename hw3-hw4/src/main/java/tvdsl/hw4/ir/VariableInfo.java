package tvdsl.hw4.ir;

import tvdsl.hw3.types.Type;

public class VariableInfo {
    public final String name;
    public final Type type;

    public VariableInfo(String name, Type type) {
        this.name = name;
        this.type = type;
    }
}