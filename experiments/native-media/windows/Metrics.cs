using System;
using System.Collections.Generic;
using System.Globalization;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Media;
using Map = System.Collections.Generic.Dictionary<string,object>;

sealed class Metrics {
    double resumeMax;
    readonly Dictionary<string,TextBlock> values=new Dictionary<string,TextBlock>();
    static readonly CultureInfo culture=CultureInfo.GetCultureInfo("ru-RU");
    static readonly Brush muted=new SolidColorBrush(Color.FromRgb(175,175,175));
    public static string Text(Map row,string key) {
        object value;
        return row!=null && row.TryGetValue(key,out value) && value!=null ? value.ToString() : "—";
    }
    public static string N(Map row,string key,string unit="",int digits=1) {
        object value;
        if (row==null || !row.TryGetValue(key,out value) || value==null) return "—";
        return Convert.ToDouble(value).ToString("F"+digits,culture)+unit;
    }
    public static string Size(Map row) {
        return row!=null && row.ContainsKey("width") && row.ContainsKey("height") ?
            Text(row,"width")+" × "+Text(row,"height") : "—";
    }
    public Metrics(UniformGrid container) {
        Add(container,"Отправитель",new [] {
            "capture|Захват","fps|Кодирование","sent|Отправлено","source|Источник","video|Поток",
            "encodeMs|На кадр","acquireMs|Получение DXGI","submitMs|Подача на GPU",
            "cpu|CPU Extend","gpu|GPU целиком","busy|NVENC","ramMiB|Память","vramMiB|Видеопамять"
        });
        Add(container,"Передача",new [] {
            "mbps|Битрейт","target|Цель NVENC","rtt|RTT WebSocket","jitterMs|Джиттер",
            "bufferMs|Буфер приёма","loss|Потери","lost|Пакетов потеряно","sendMs|Передача в трек",
            "limit|Лимит FPS","avc|H.264 Level","gapP95|Интервал p95","over50|Паузы > 50 мс","retries|Восстановления",
            "repeats|Повторы кадра","resumeMaxMs|После паузы, макс."
        });
        Add(container,"Приёмник",new [] {
            "decode|Декодирование","shown|Вывод","screen|Разрешение","decodeMs|На декодирование",
            "eglMs|Вывод EGL","dropped|Пропуски","renderGaps|Паузы EGL","maxGapMs|Макс. пауза",
            "freezes|Фризы","freezeMs|Сумма пауз","hardware|Аппаратный","decoder|Декодер"
        });
    }
    void Add(UniformGrid grid,string title,string[] rows) {
        var panel=new StackPanel();
        grid.Children.Add(new Border {Background=new SolidColorBrush(Color.FromRgb(26,26,26)),
            CornerRadius=new CornerRadius(12),Padding=new Thickness(14),Margin=new Thickness(7,0,7,0),Child=panel});
        panel.Children.Add(new TextBlock {Text=title,FontSize=16,FontWeight=FontWeights.SemiBold,Margin=new Thickness(0,0,0,10)});
        foreach(var line in rows) {
            var parts=line.Split('|');
            var dock=new DockPanel {Margin=new Thickness(0,4,0,4)};
            var label=new TextBlock {Text=parts[1],Foreground=muted,FontSize=13};
            var value=new TextBlock {Text="—",FontSize=13,TextWrapping=TextWrapping.Wrap,TextAlignment=TextAlignment.Right};
            if (parts[0]=="decoder") { DockPanel.SetDock(label,Dock.Top);value.TextAlignment=TextAlignment.Left; }
            if (parts[0]=="resumeMaxMs")
                dock.ToolTip="Максимальное время от получения первого кадра после паузы от 250 мс до передачи в WebRTC за сеанс. Без сети и вывода на телефоне.";
            dock.Children.Add(label);dock.Children.Add(value);panel.Children.Add(dock);
            values.Add(parts[0],value);
        }
    }
    public void Set(string key,string value) { values[key].Text=value; }
    public void Clear() { resumeMax=0; foreach(var t in values.Values) t.Text="—"; }
    void Group(Map row,string keys,string unit,int digits) {
        foreach(string key in keys.Split(' ')) Set(key,N(row,key,unit,digits));
    }
    public void Update(string kind,Map row) {
        if (kind=="tx") {
            Group(row,"capture fps sent"," FPS",1);
            Group(row,"encodeMs acquireMs submitMs sendMs gapP95"," мс",2);
            if (row.ContainsKey("resumeMaxMs")) {
                resumeMax=Math.Max(resumeMax,Convert.ToDouble(row["resumeMaxMs"]));
                Set("resumeMaxMs",resumeMax.ToString("F2",culture)+" мс");
            }
            Group(row,"mbps target"," Мбит/с",1);
            Group(row,"over50 retries repeats","",0);
            Set("video",Size(row));
            Set("limit",Text(row,"fpsLimit"));
            Set("avc",row.ContainsKey("avcLevel")?(Convert.ToDouble(row["avcLevel"])/10).ToString("F1",CultureInfo.InvariantCulture):"—");
        } else if (kind=="rx") {
            Group(row,"decode shown"," FPS",1);
            Group(row,"decodeMs jitterMs bufferMs eglMs maxGapMs"," мс",1);
            Group(row,"lost dropped renderGaps freezes","",0);
            Group(row,"loss"," %",2);
            Group(row,"freezeMs"," мс",0);
            Set("screen",Size(row));
            Set("hardware",Text(row,"hw")=="1"?"Да":Text(row,"hw")=="0"?"Нет":"—");
            Set("decoder",Text(row,"decoder"));
        } else if (kind=="system") {
            Group(row,"cpu gpu busy"," %",1);
            Group(row,"ramMiB vramMiB"," МиБ",0);
        }
    }
}
