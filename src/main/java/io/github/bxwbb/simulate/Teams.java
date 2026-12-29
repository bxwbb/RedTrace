package io.github.bxwbb.simulate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 当前游戏上下文中的记分板团队集合，保持团队创建顺序。 */
public final class Teams {
    private final Map<String, Team> teams = new LinkedHashMap<>();

    public boolean addTeam(String name, String displayName) {
        if (teams.containsKey(name)) {
            return false;
        }
        teams.put(name, new Team(name, displayName));
        return true;
    }

    /** 从上下文文件恢复团队；成员如果重复出现在旧文件中，只保留在最后加载的团队。 */
    public boolean add(Team team) {
        Objects.requireNonNull(team, "team");
        if (teams.containsKey(team.name())) {
            return false;
        }
        Team copy = team.copy();
        for (Team existing : teams.values()) {
            existing.removeMembers(copy.members());
        }
        teams.put(copy.name(), copy);
        return true;
    }

    public Team find(String name) {
        return teams.get(name);
    }

    public boolean contains(String name) {
        return teams.containsKey(name);
    }

    public int size() {
        return teams.size();
    }

    public List<String> names() {
        return List.copyOf(teams.keySet());
    }

    /** 按创建顺序返回团队深拷贝，供持久化和调试树读取。 */
    public List<Team> all() {
        List<Team> copies = new ArrayList<>(teams.size());
        for (Team team : teams.values()) {
            copies.add(team.copy());
        }
        return List.copyOf(copies);
    }

    public Team remove(String name) {
        return teams.remove(name);
    }

    public Team teamOf(String holder) {
        for (Team team : teams.values()) {
            if (team.containsMember(holder)) {
                return team;
            }
        }
        return null;
    }

    public String teamNameOf(String holder) {
        Team team = teamOf(holder);
        return team == null ? null : team.name();
    }

    public int join(String teamName, List<String> holders) {
        Team target = teams.get(teamName);
        if (target == null) {
            throw new IllegalArgumentException("团队 " + teamName + " 不存在");
        }
        int count = 0;
        for (String holder : holders) {
            Team previous = teamOf(holder);
            if (previous != null && previous != target) {
                previous.removeMember(holder);
            }
            target.addMember(holder);
            count++;
        }
        return count;
    }

    public int leave(List<String> holders) {
        int count = 0;
        for (String holder : holders) {
            Team team = teamOf(holder);
            if (team != null && team.removeMember(holder)) {
                count++;
            }
        }
        return count;
    }

    public int empty(String teamName) {
        Team team = teams.get(teamName);
        if (team == null) {
            throw new IllegalArgumentException("团队 " + teamName + " 不存在");
        }
        return team.clearMembers();
    }

    public void clear() {
        teams.clear();
    }

    public Teams copy() {
        Teams copy = new Teams();
        for (Map.Entry<String, Team> entry : teams.entrySet()) {
            copy.teams.put(entry.getKey(), entry.getValue().copy());
        }
        return copy;
    }
}
