# free sentences (Common Voice, CC0) and my own short words, mixed so that every part of the list is balanced
import re,random,json
random.seed(12)   # raw texts: common-voice commit 913cb7a6eedc177d07eeef9b3ea3191072d5baaf
SHORT={'en':'''Yes. No. Okay. Back. Home. Settings. Menu. Search. Send. Delete. Save. Cancel. Close. Open. Edit. Copy. Paste. Share. Next. Previous. Play. Pause. Stop. Start. On. Off. Up. Down. Left. Right. At. It. In. Out. To. For. Of. And. But. Or. If. So. We. You. He. She. They. Me. Us. Who? What? When? Where? Why? How? Button. Link. Heading. Checked. Not checked. Selected. Double tap to activate. Battery. Wi-Fi. Bluetooth. Volume. Messages. Phone. Contacts. Camera. Calendar. Clock. Alarm. Weather. Music. Photos. Email. Password. Username. Sign in. Sign out. Download. Upload. Update. Install. Loading. Done. Error. Warning. Help. More. Less. Today. Yesterday. Tomorrow. Monday. Tuesday. Wednesday. Thursday. Friday. Saturday. Sunday. One. Two. Three. Four. Five. Six. Seven. Eight. Nine. Ten. Eleven. Twelve. Twenty. Thirty. Fifty. One hundred. One thousand. Hello. Goodbye. Please. Thanks. Sorry. Great! Wow! Really? Reply. Shadow. Page. Line. Word. Text. New. Old. Good. Bad. Big. Small. Red. Blue. Green. White. Black. Mom. Dad. Friend. Water. Bread. Street. House. Door. Window. Capital letter. Space. Comma. Dot. Question mark. Exclamation mark. Dash.''',
'ru':'''Да. Нет. Хорошо. Назад. Домой. Настройки. Меню. Поиск. Отправить. Удалить. Сохранить. Отмена. Закрыть. Открыть. Изменить. Копировать. Вставить. Поделиться. Далее. Пауза. Стоп. Старт. Включено. Выключено. Вверх. Вниз. Влево. Вправо. И. А. Но. Или. Если. Так. Мы. Ты. Вы. Он. Она. Они. Я. Мне. Нам. Кто? Что? Когда? Где? Почему? Как? Зачем? Кнопка. Ссылка. Заголовок. Отмечено. Не отмечено. Выбрано. Коснитесь дважды. Батарея. Громкость. Сообщения. Телефон. Контакты. Камера. Календарь. Часы. Будильник. Погода. Музыка. Фотографии. Почта. Пароль. Логин. Войти. Выйти. Скачать. Загрузить. Обновить. Установить. Загрузка. Готово. Ошибка. Внимание. Помощь. Ещё. Больше. Меньше. Сегодня. Вчера. Завтра. Понедельник. Вторник. Среда. Четверг. Пятница. Суббота. Воскресенье. Один. Два. Три. Четыре. Пять. Шесть. Семь. Восемь. Девять. Десять. Одиннадцать. Двенадцать. Двадцать. Тридцать. Пятьдесят. Сто. Тысяча. Привет. Пока. Пожалуйста. Спасибо. Извините. Отлично! Ого! Правда? Ответить. Тень. Страница. Строка. Слово. Текст. Новый. Старый. Хороший. Плохой. Большой. Маленький. Красный. Синий. Зелёный. Белый. Чёрный. Мама. Папа. Друг. Вода. Хлеб. Улица. Дом. Дверь. Окно. Заглавная буква. Пробел. Запятая. Точка. Вопросительный знак. Восклицательный знак. Тире. Щи. Ёж. Эхо. Ыва. Объём. Подъезд. Вьюга. Съезд.'''.replace(' Ыва.','')}
BAD={'en':r'\b(sex\w*|rape\w*|kill\w*|nigg\w*|fuck\w*|shit\w*|bitch\w*|whore\w*|negro\w*|naked|suicid\w*|nazi\w*|hitler\w*|jew\w*|exterminat\w*|genocid\w*|murder\w*|muslim\w*|terroris\w*|porn\w*|corpse\w*|slave\w*)\b','ru':r'\b(секс\w*|изнасил\w*|убий\w*|убил\w*|жид\w*|сук[аи]|бляд\w*|шлюх\w*|нагот\w*|самоубий\w*|гитлер\w*|фашис\w*|негр\w*|застрел\w*|еврей\w*|еврее\w*|нацис\w*|геноцид\w*|террор\w*|расов\w*|расизм\w*|порно\w*|труп\w*|повес[иь]\w*|раб[аыуо]?м?)\b'}
OK={'en':r"[A-Z][A-Za-z ,'’;:—-]+[a-z][.?!]",'ru':r'[А-ЯЁ][А-Яа-яЁё ,;:—-]+[а-яё][.?!]'}
for l in('en','ru'):
    S=set()
    UN=re.compile(r'(конференц|резолюц|комитет|делегац|разоруж|конвенц|совет[аеу]? |государств|мандат|международн|договор|региональн|переговор|оружи|ассамбле|председател|организац)')
    src=[(t,0) for t in open(f'texts/raw/{l}-sentence-collector.txt')]+([(t,1) for t in open('texts/raw/en-wiki.txt')] if l=='en' else [])
    for t,wiki in src:
        t=re.sub(r'\s+',' ',t.strip()).replace('’',"'").replace(' - ',' — ').replace(' – ',' — ')
        if not re.fullmatch(OK[l],t) or not 12<=len(t)<=170 or re.search(BAD[l],t.lower()): continue
        w=t.rstrip('.?!').split()
        if any(len(x.strip(",;:'-"))>1 and x.strip(",;:'-").isupper() for x in w) or re.search(r'\b(Mr|Mrs|Dr|St|vs|etc|г|гг|др|им|ул|т)\b\.?',t) or len(re.findall(r'(?<!^)\b[A-ZА-ЯЁ]',t[1:]))>2 or max(map(len,w))>18 or len(w)<3: continue
        if l=='en' and t.count("'")>2: continue
        if wiki and len(t)<90 or l=='ru' and UN.search(t.lower()) and random.random()>.12: continue
        S.add(t)
    seen={};
    for t in sorted(S): seen.setdefault(re.sub(r'\W','',t.lower())[:22],[]).append(t)       # not many sentences with the same beginning
    S=[random.choice(v) for v in seen.values()]; random.shuffle(S); kind=lambda t:'q' if t[-1]=='?' else 'x' if t[-1]=='!' else 's' if len(t)<40 else 'm' if len(t)<90 else 'l'
    P={k:[t for t in S if kind(t)==k] for k in 'qxsml'}; print(l,len(S),{k:len(v) for k,v in P.items()}); words=re.findall(r"[^.?!]+[.?!]",SHORT[l]); words=[w.strip() for w in words]
    half={w:{k:v[n::2] for k,v in P.items()} for n,w in enumerate(('woman','man'))}
    for who in('woman','man'):
        P=half[who]; out=[]; short=[]
        while len(out)<18000 and len(P['m'])>=10:
            block=[]
            for k,n in(('q',2),('x',1),('s',3),('m',7),('l',6)): block+=[P[k].pop() for _ in range(min(n,len(P[k])))]
            block.append(P['m'].pop()+' '+P['m'].pop())                  # two sentences in one go, for the pause between them
            for _ in range(2):
                if not short: short=words[:]; random.shuffle(short)
                block.append(short.pop())
            random.shuffle(block); out+=block
        json.dump(out,open(f'texts/{l}-{who}.json','w'),ensure_ascii=False,indent=0); print(l,who,len(out),'lines, about %.1f h'%(sum(len(t)/15.5+.2 for t in out)/3600),'left',{k:len(v) for k,v in P.items()})
