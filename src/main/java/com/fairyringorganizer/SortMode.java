package com.fairyringorganizer;

public enum SortMode
{
    MANUAL("Manual"),
    NAME("Name (A-Z)"),
    CODE("Code (A-Z)");

    private final String displayName;

    SortMode(String displayName)
    {
        this.displayName = displayName;
    }

    @Override
    public String toString()
    {
        return displayName;
    }
}
