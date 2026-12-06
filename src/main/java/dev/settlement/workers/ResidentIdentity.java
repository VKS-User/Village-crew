package dev.settlement.workers;

import java.util.Random;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

final class ResidentIdentity {
    private static final String[] MEN={"Андрей","Борис","Василий","Владимир","Глеб","Григорий","Даниил","Демьян","Егор","Иван","Илья","Кирилл",
        "Константин","Лев","Макар","Матвей","Михаил","Назар","Никита","Олег","Павел","Пётр","Прохор","Савва","Семён","Степан","Тимофей","Фёдор","Яков","Ярослав"};
    private static final String[] WOMEN={"Агата","Авдотья","Алёна","Анастасия","Анна","Варвара","Василиса","Вера","Дарья","Евдокия","Елена","Елизавета",
        "Ирина","Кира","Любовь","Мария","Надежда","Наталья","Ольга","Полина","Прасковья","Софья","Таисия","Тамара","Ульяна","Юлия","Яна"};
    private static final String[] FAMILIES={"Абрамов","Белов","Берёзов","Богданов","Волков","Воронов","Громов","Данилов","Ермаков","Жуков",
        "Зайцев","Зорин","Зуев","Карпов","Климов","Козлов","Котов","Крылов","Кузнецов","Лебедев","Лисов","Медведев","Мельников",
        "Миронов","Морозов","Никитин","Орлов","Осипов","Павлов","Поляков","Романов","Рыбаков","Сидоров","Смирнов","Соболев",
        "Соколов","Соловьёв","Титов","Уваров","Фёдоров","Хохлов","Шишкин","Яковлев"};
    private ResidentIdentity(){}
    static String generated(UUID id){
        var rng=new Random(id.getMostSignificantBits()^Long.rotateLeft(id.getLeastSignificantBits(),19));
        boolean female=rng.nextBoolean();var names=female?WOMEN:MEN;
        return names[rng.nextInt(names.length)]+" "+FAMILIES[rng.nextInt(FAMILIES.length)]+(female?"а":"");
    }
    private static boolean placeholder(Component c){
        return c==null||c.getContents() instanceof TranslatableContents t&&t.getKey().equals("settlementworkers.worker_name");
    }
    static void ensure(Worker w){if(placeholder(w.getCustomName()))w.setCustomName(Component.literal(generated(w.getUUID())));}
    static String name(Worker w){var custom=w.getCustomName();return placeholder(custom)?generated(w.getUUID()):custom.getString();}
}
