package ues.edu.sv.proyect_bs;

import android.app.TimePickerDialog;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.switchmaterial.SwitchMaterial;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import ues.edu.sv.proyect_bs.data.AppDB;
import ues.edu.sv.proyect_bs.modelos.Barberos;
import ues.edu.sv.proyect_bs.modelos.CronogramaBarbero;
import ues.edu.sv.proyect_bs.modelos.HorarioAtencionBase;
import ues.edu.sv.proyect_bs.modelos.HorarioAtencionDiario;
import ues.edu.sv.proyect_bs.modelos.HorarioDiaBase;
import ues.edu.sv.proyect_bs.modelos.Persona;
import ues.edu.sv.proyect_bs.modelos.TurnoBaseBarbero;
import ues.edu.sv.proyect_bs.modelos.TurnosBase;

final class CronogramaBarberoController implements AdminViewController {
    private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ISO_LOCAL_DATE;
    private final MainActivity host;
    private final AppDB database;
    private final AuthApiClient apiClient = new AuthApiClient();
    private final SincronizacionLocal sincronizacionLocal;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final long barberId;

    private Barberos barber;
    private String barberName = "";
    private HorarioAtencionBase attentionBase;
    private TurnoBaseBarbero baseAssignment;
    private final Map<Long, TurnosBase> shiftsById = new HashMap<>();
    private final Map<Long, TurnoBaseBarbero> assignmentsByShiftId = new HashMap<>();
    private final List<TurnosBase> availableShifts = new ArrayList<>();
    private final List<ScheduleDay> scheduleDays = new ArrayList<>();

    CronogramaBarberoController(MainActivity host) {
        this.host = host;
        database = AppDB.getInstance(host);
        sincronizacionLocal = new SincronizacionLocal(host);
        barberId = host.getSelectedScheduleBarberId();
    }

    @Override
    public void configure() {
        host.findViewById(R.id.toolbar_personal_schedule).setOnClickListener(v ->
                host.showScreen(R.layout.pantalla_cronograma_barberos));
        host.findViewById(R.id.action_base_shift).setOnClickListener(v ->
                showBarberBaseShiftEditor());
        updateWeekLabel();
        if (barberId <= 0L) {
            Toast.makeText(host, "Sincroniza el barbero antes de crear su cronograma.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        loadWeek(false, () -> sincronizacionLocal.sincronizarCronogramasBarbero(
                SessionManager.getToken(host), (ok, failed) -> loadWeek()));
    }

    private void updateWeekLabel() {
        LocalDate start = LocalDate.now().with(
                java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        DateTimeFormatter format = DateTimeFormatter.ofPattern("dd/MM", Locale.getDefault());
        TextView label = host.findViewById(R.id.schedule_week_label);
        label.setText("Semana actual  " + start.format(format)
                + " - " + start.plusDays(6).format(format));
    }

    private void loadWeek() {
        loadWeek(true, null);
    }

    private void loadWeek(boolean generateMissing, Runnable afterLoad) {
        LocalDate start = LocalDate.now().with(
                java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        String from = start.format(ISO_DATE);
        String until = start.plusDays(6).format(ISO_DATE);

        executor.execute(() -> {
            barber = database.barberosDAO().obtenerPorId(barberId);
            if (barber == null) {
                host.runOnUiThread(() -> Toast.makeText(host,
                        "No se encontró el barbero seleccionado.",
                        Toast.LENGTH_LONG).show());
                return;
            }
            Persona person = barber.idpersona == null
                    ? null : database.personaDAO().obtenerPorId(barber.idpersona);
            barberName = fullName(person);
            attentionBase = database.horarioAtencionBaseDAO()
                    .obtenerTodos().stream().findFirst().orElse(null);
            availableShifts.clear();
            shiftsById.clear();
            assignmentsByShiftId.clear();
            for (TurnosBase shift : database.turnosBaseDAO().obtenerTodos()) {
                availableShifts.add(shift);
                shiftsById.put(shift.idturnosbase, shift);
            }
            List<TurnoBaseBarbero> assignments =
                    database.turnoBaseBarberoDAO().obtenerTodos().stream()
                            .filter(item -> item.idbarbero == barberId)
                            .collect(Collectors.toList());
            baseAssignment = assignments.isEmpty() ? null : assignments.get(0);
            for (TurnoBaseBarbero assignment : assignments) {
                if (assignment.idhorarios > 0L) {
                    assignmentsByShiftId.put(assignment.idhorarios, assignment);
                }
            }
            List<ShiftTemplate> templates = resolveTemplates(assignments);
            List<HorarioAtencionDiario> dailyHours =
                    database.horarioAtencionDiarioDAO().obtenerEntreFechas(from, until);
            List<HorarioDiaBase> weeklyHours =
                    database.horarioDiaBaseDAO().obtenerTodos();
            Map<String, HorarioAtencionDiario> dailyByDate = new HashMap<>();
            for (HorarioAtencionDiario daily : dailyHours) {
                dailyByDate.put(daily.fecha, daily);
            }
            Map<String, HorarioDiaBase> weeklyByDay = new HashMap<>();
            for (HorarioDiaBase weekly : weeklyHours) {
                if (weekly.dia != null) {
                    weeklyByDay.put(normalize(weekly.dia), weekly);
                }
            }
            List<CronogramaBarbero> existing = database.cronogramaBarberoDAO()
                    .obtenerPorBarberoYFechas(barberId, from, until);
            Map<String, List<CronogramaBarbero>> schedulesByDate = new HashMap<>();
            for (CronogramaBarbero schedule : existing) {
                schedulesByDate.computeIfAbsent(schedule.fecha,
                        ignored -> new ArrayList<>()).add(schedule);
            }

            List<ScheduleDay> loadedDays = new ArrayList<>();
            long nextTemporaryId = nextTemporaryId();
            for (int index = 0; index < 7; index++) {
                LocalDate date = start.plusDays(index);
                String dateKey = date.format(ISO_DATE);
                boolean closed = isClosed(date, dailyByDate.get(dateKey),
                        weeklyByDay.get(dayName(date.getDayOfWeek())));
                List<CronogramaBarbero> daySchedules =
                        schedulesByDate.getOrDefault(dateKey, new ArrayList<>());
                if (generateMissing && !closed
                        && daySchedules.isEmpty() && !templates.isEmpty()) {
                    daySchedules = new ArrayList<>();
                    for (ShiftTemplate template : templates) {
                        CronogramaBarbero generated =
                                createSchedule(dateKey, template, nextTemporaryId--);
                        database.cronogramaBarberoDAO().insertar(generated);
                        queueAndSend(generated, false, false);
                        daySchedules.add(generated);
                    }
                }
                loadedDays.add(new ScheduleDay(date, closed,
                        new ArrayList<>(daySchedules)));
            }
            host.runOnUiThread(() -> {
                scheduleDays.clear();
                scheduleDays.addAll(loadedDays);
                updateHeader(templates);
                renderWeek();
                if (afterLoad != null) {
                    afterLoad.run();
                }
            });
        });
    }

    private long nextTemporaryId() {
        long minimum = 0L;
        for (CronogramaBarbero schedule
                : database.cronogramaBarberoDAO().obtenerTodos()) {
            minimum = Math.min(minimum, schedule.idcronogramabarbero);
        }
        return minimum - 1L;
    }

    private List<ShiftTemplate> resolveTemplates(List<TurnoBaseBarbero> assignments) {
        List<ShiftTemplate> templates = new ArrayList<>();
        boolean useAttentionBase = assignments.isEmpty();
        for (TurnoBaseBarbero assignment : assignments) {
            TurnosBase shift = assignment.idhorarios <= 0L
                    ? null : shiftsById.get(assignment.idhorarios);
            if (shift == null) {
                useAttentionBase = true;
                break;
            }
            templates.add(new ShiftTemplate(shift.idturnosbase,
                    Boolean.TRUE.equals(assignment.receso),
                    assignment.horarioinicioreceso, assignment.horafinreceso));
        }
        if (useAttentionBase) {
            templates.clear();
            if (attentionBase != null && attentionBase.apertura != null
                    && attentionBase.cierre != null) {
                templates.add(new ShiftTemplate(0L,
                        Boolean.TRUE.equals(attentionBase.recesobase),
                        attentionBase.inicioreceso, attentionBase.finreceso));
            }
        }
        return templates;
    }

    private CronogramaBarbero createSchedule(
            String date, ShiftTemplate template, long temporaryId) {
        CronogramaBarbero schedule = new CronogramaBarbero();
        schedule.idcronogramabarbero = temporaryId;
        schedule.fecha = date;
        schedule.idbarbero = barberId;
        schedule.idhorario = template.shiftId;
        schedule.receso = template.hasBreak;
        schedule.horainicioreceso = template.breakStart;
        schedule.horafinreceso = template.breakEnd;
        schedule.retirotemprano = false;
        return schedule;
    }

    private void queueAndSend(
            CronogramaBarbero schedule, boolean editing, boolean showError) {
        String method = editing && schedule.idcronogramabarbero > 0L ? "PUT" : "POST";
        OperacionesPendientes.guardarJsonReemplazando(host,
                "cronograma_barbero", method, schedule.idcronogramabarbero,
                new com.google.gson.Gson().toJson(schedule));
        apiClient.saveBarberSchedule(SessionManager.getToken(host), schedule,
                "PUT".equals(method), new AuthApiClient.BarberScheduleCallback() {
                    @Override
                    public void onSuccess(CronogramaBarbero saved) {
                        executor.execute(() -> {
                            if ("POST".equals(method)) {
                                CronogramaBarbero temporary =
                                        database.cronogramaBarberoDAO()
                                                .obtenerPorId(schedule.idcronogramabarbero);
                                if (temporary != null) {
                                    database.cronogramaBarberoDAO().eliminar(temporary);
                                }
                            }
                            database.cronogramaBarberoDAO().insertar(saved);
                            database.operacionPendienteDAO()
                                    .eliminarPorRecursoYRegistro(
                                            "cronograma_barbero",
                                            schedule.idcronogramabarbero);
                            host.runOnUiThread(this::refreshAfterSave);
                        });
                    }

                    private void refreshAfterSave() {
                        loadWeek();
                    }

                    @Override
                    public void onError(String message) {
                        android.util.Log.w("CronogramaBarbero",
                                "El cronograma quedó pendiente de sincronización: " + message);
                        if (showError) {
                            host.runOnUiThread(() ->
                                    Toast.makeText(host, message, Toast.LENGTH_LONG).show());
                        }
                    }
                });
    }

    private void updateHeader(List<ShiftTemplate> templates) {
        TextView summary = host.findViewById(R.id.schedule_base_summary);
        List<String> shiftNames = new ArrayList<>();
        List<String> ranges = new ArrayList<>();
        for (ShiftTemplate template : templates) {
            TurnosBase shift = shiftsById.get(template.shiftId);
            shiftNames.add(shift == null ? "Horario de atención base"
                    : safe(shift.enunciadoturno, "Turno base"));
            ranges.add(formatTimeRange(
                    shift == null ? attentionBase.apertura : shift.inicio,
                    shift == null ? attentionBase.cierre : shift.fin));
        }
        String turnLabel = shiftNames.isEmpty()
                ? "Sin horario base configurado"
                : android.text.TextUtils.join(", ", shiftNames);
        String hoursLabel = ranges.isEmpty()
                ? "Sin horario configurado"
                : android.text.TextUtils.join(", ", ranges);
        summary.setText("Datos Turno Base\nTurno: " + turnLabel + "\nHorario: " + hoursLabel);
        com.google.android.material.appbar.MaterialToolbar toolbar =
                host.findViewById(R.id.toolbar_personal_schedule);
        toolbar.setSubtitle("Cronograma " + (barberName.isEmpty()
                ? "del barbero" : barberName));
    }

    private void renderWeek() {
        LinearLayout list = host.findViewById(R.id.schedule_week_list);
        list.removeAllViews();
        int closedDays = 0;
        int breakCount = 0;
        for (ScheduleDay day : scheduleDays) {
            if (day.closed) {
                closedDays++;
                addScheduleCard(list, day, null);
                continue;
            }
            if (day.schedules.isEmpty()) {
                addScheduleCard(list, day, null);
                continue;
            }
            for (CronogramaBarbero schedule : day.schedules) {
                if (schedule.receso) {
                    breakCount++;
                }
                addScheduleCard(list, day, schedule);
            }
        }
        ((TextView) host.findViewById(R.id.schedule_closed_days))
                .setText("Cierres  " + closedDays + "/7");
        ((TextView) host.findViewById(R.id.schedule_break_days))
                .setText("Recesos  " + breakCount);
    }

    private void addScheduleCard(
            LinearLayout list, ScheduleDay day, CronogramaBarbero schedule) {
        View card = LayoutInflater.from(host).inflate(
                R.layout.item_admin_daily_shift, list, false);
        boolean past = day.date.isBefore(LocalDate.now());
        TextView date = card.findViewById(R.id.daily_shift_date);
        TextView hours = card.findViewById(R.id.daily_shift_hours);
        TextView breakTime = card.findViewById(R.id.daily_shift_break);
        TextView avatar = card.findViewById(R.id.disabled_daily_avatar);
        View workStatus = card.findViewById(R.id.daily_shift_work_status);
        View activeSwitch = card.findViewById(R.id.daily_shift_active);
        View edit = card.findViewById(R.id.action_edit_daily_shift);
        activeSwitch.setVisibility(View.GONE);
        workStatus.setVisibility(View.GONE);
        date.setText(day.date.format(DateTimeFormatter.ofPattern(
                "EEE dd/MM/yyyy", new Locale("es", "ES"))));
        avatar.setText(dayInitial(day.date.getDayOfWeek()));

        if (day.closed) {
            hours.setText("Cerrado");
            breakTime.setText("Día de cierre general");
            edit.setVisibility(View.GONE);
        } else if (schedule == null) {
            hours.setText("Sin horario generado");
            breakTime.setText("Verifica el horario base");
            edit.setVisibility(View.GONE);
        } else {
            TurnosBase shift = shiftsById.get(schedule.idhorario);
            String start = shift == null
                    ? attentionBase == null ? null : attentionBase.apertura
                    : shift.inicio;
            String end = shift == null
                    ? attentionBase == null ? null : attentionBase.cierre
                    : shift.fin;
            hours.setText(formatTimeRange(start, end));
            breakTime.setText(schedule.receso
                    ? formatTimeRange(schedule.horainicioreceso,
                            schedule.horafinreceso)
                    : "Sin receso");
            workStatus.setVisibility(View.VISIBLE);
            if (past) {
                edit.setVisibility(View.GONE);
                edit.setEnabled(false);
                edit.setOnClickListener(null);
                activeSwitch.setVisibility(View.GONE);
                activeSwitch.setEnabled(false);
                ((SwitchMaterial) activeSwitch).setOnCheckedChangeListener(null);
            } else {
                SwitchMaterial statusSwitch = (SwitchMaterial) activeSwitch;
                statusSwitch.setVisibility(View.VISIBLE);
                statusSwitch.setEnabled(true);
                statusSwitch.setOnCheckedChangeListener(null);
                statusSwitch.setChecked(schedule.estado);
                statusSwitch.setOnCheckedChangeListener((button, checked) ->
                        confirmWorkStatusChange(schedule, card, workStatus,
                                statusSwitch, checked));
                edit.setVisibility(View.VISIBLE);
                edit.setEnabled(true);
                edit.setAlpha(1f);
                edit.setOnClickListener(v -> showScheduleEditor(day, schedule));
            }
        }
        host.applyDarkModeToView(card);
        if (day.closed || schedule == null || past) {
            host.setDisabledCard(card, -1);
        } else if (schedule.estado) {
            applyActiveScheduleAppearance(card);
        } else {
            applyInactiveScheduleAppearance(card);
        }
        if (schedule != null) {
            setWorkStatusIndicator(workStatus, schedule.estado);
        }
        list.addView(card);
    }

    private void setWorkStatusIndicator(View statusView, boolean worked) {
        TextView label = (TextView) statusView;
        label.setText(worked ? "Se trabajó" : "No se trabajó");
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(12));
        if (worked) {
            label.setTextColor(android.graphics.Color.rgb(20, 122, 62));
            background.setColor(host.isDarkMode()
                    ? android.graphics.Color.rgb(35, 78, 52)
                    : android.graphics.Color.rgb(220, 245, 228));
        } else {
            label.setTextColor(android.graphics.Color.rgb(180, 55, 55));
            background.setColor(host.isDarkMode()
                    ? android.graphics.Color.rgb(82, 48, 48)
                    : android.graphics.Color.rgb(248, 224, 224));
        }
        label.setBackground(background);
    }

    private void applyActiveScheduleAppearance(View card) {
        applyScheduleCardSurface(card);
        card.setAlpha(1f);
        TextView date = card.findViewById(R.id.daily_shift_date);
        TextView hours = card.findViewById(R.id.daily_shift_hours);
        TextView breakTime = card.findViewById(R.id.daily_shift_break);
        TextView avatar = card.findViewById(R.id.disabled_daily_avatar);
        date.setTextColor(host.isDarkMode()
                ? android.graphics.Color.rgb(238, 238, 238)
                : android.graphics.Color.rgb(119, 119, 119));
        hours.setTextColor(android.graphics.Color.rgb(213, 169, 22));
        hours.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(
                android.graphics.Color.rgb(213, 169, 22)));
        breakTime.setTextColor(android.graphics.Color.rgb(20, 122, 62));
        breakTime.setCompoundDrawableTintList(
                android.content.res.ColorStateList.valueOf(android.graphics.Color.rgb(20, 122, 62)));
        avatar.setBackgroundResource(R.drawable.bg_module_staff);
        avatar.setTextColor(android.graphics.Color.rgb(25, 122, 138));
        avatar.setBackgroundTintList(null);
    }

    private void applyInactiveScheduleAppearance(View card) {
        applyScheduleCardSurface(card);
        card.setAlpha(1f);
        int gray = android.graphics.Color.rgb(117, 117, 117);
        TextView date = card.findViewById(R.id.daily_shift_date);
        TextView hours = card.findViewById(R.id.daily_shift_hours);
        TextView breakTime = card.findViewById(R.id.daily_shift_break);
        TextView avatar = card.findViewById(R.id.disabled_daily_avatar);
        date.setTextColor(gray);
        hours.setTextColor(gray);
        hours.setCompoundDrawableTintList(
                android.content.res.ColorStateList.valueOf(gray));
        breakTime.setTextColor(gray);
        breakTime.setCompoundDrawableTintList(
                android.content.res.ColorStateList.valueOf(gray));
        avatar.setBackgroundResource(R.drawable.bg_module_staff);
        avatar.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                android.graphics.Color.rgb(190, 190, 190)));
        avatar.setTextColor(gray);
    }

    private void applyScheduleCardSurface(View card) {
        if (card instanceof MaterialCardView) {
            MaterialCardView materialCard = (MaterialCardView) card;
            materialCard.setCardBackgroundColor(host.isDarkMode()
                    ? android.graphics.Color.rgb(35, 38, 43)
                    : android.graphics.Color.WHITE);
            materialCard.setStrokeColor(host.isDarkMode()
                    ? android.graphics.Color.rgb(61, 66, 74)
                    : android.graphics.Color.rgb(181, 181, 181));
        }
    }

    private void confirmWorkStatusChange(
            CronogramaBarbero schedule,
            View card,
            View workStatus,
            SwitchMaterial statusSwitch,
            boolean newState) {
        final boolean[] confirmed = {false};
        AlertDialog dialog = new MaterialAlertDialogBuilder(host)
                .setTitle("Confirmar cambio")
                .setMessage(newState
                        ? "¿Confirmas que este horario sí fue trabajado?"
                        : "¿Confirmas que este horario no fue trabajado?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Confirmar", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog
                .getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                    confirmed[0] = true;
                    schedule.estado = newState;
                    setWorkStatusIndicator(workStatus, newState);
                    if (newState) {
                        applyActiveScheduleAppearance(card);
                    } else {
                        applyInactiveScheduleAppearance(card);
                    }
                    dialog.dismiss();
                    executor.execute(() -> {
                        database.cronogramaBarberoDAO().insertar(schedule);
                        queueAndSend(schedule, true, true);
                    });
                }));
        dialog.setOnDismissListener(ignored -> {
            if (!confirmed[0]) {
                statusSwitch.setOnCheckedChangeListener(null);
                statusSwitch.setChecked(!newState);
                statusSwitch.setOnCheckedChangeListener((button, checked) ->
                        confirmWorkStatusChange(schedule, card, workStatus,
                                statusSwitch, checked));
            }
        });
        dialog.show();
    }

    private void showScheduleEditor(ScheduleDay day, CronogramaBarbero schedule) {
        String month = day.date.format(
                DateTimeFormatter.ofPattern("MMMM", new Locale("es", "ES")));
        String title = month.substring(0, 1).toUpperCase(new Locale("es", "ES"))
                + month.substring(1);
        showTurnBaseEditor(title, schedule.idhorario, schedule.receso,
                schedule.horainicioreceso, schedule.horafinreceso,
                (shiftId, hasBreak, breakStart, breakEnd) -> {
                    CronogramaBarbero changed = copy(schedule);
                    changed.idhorario = shiftId;
                    changed.receso = hasBreak;
                    changed.horainicioreceso = hasBreak ? breakStart : null;
                    changed.horafinreceso = hasBreak ? breakEnd : null;
                    executor.execute(() -> {
                        database.cronogramaBarberoDAO().insertar(changed);
                        queueAndSend(changed, true, true);
                        host.runOnUiThread(this::loadWeek);
                    });
                });
    }

    private void showBarberBaseShiftEditor() {
        if (barberId <= 0L) {
            Toast.makeText(host, "Selecciona un barbero válido.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        executor.execute(() -> {
            attentionBase = database.horarioAtencionBaseDAO()
                    .obtenerTodos().stream().findFirst().orElse(null);
            availableShifts.clear();
            shiftsById.clear();
            for (TurnosBase shift : database.turnosBaseDAO().obtenerTodos()) {
                availableShifts.add(shift);
                shiftsById.put(shift.idturnosbase, shift);
            }
            List<TurnoBaseBarbero> assignments =
                    database.turnoBaseBarberoDAO().obtenerTodos().stream()
                            .filter(item -> item.idbarbero == barberId)
                            .collect(Collectors.toList());
            baseAssignment = assignments.isEmpty() ? null : assignments.get(0);
            assignmentsByShiftId.clear();
            for (TurnoBaseBarbero assignment : assignments) {
                if (assignment.idhorarios > 0L) {
                    assignmentsByShiftId.put(assignment.idhorarios, assignment);
                }
            }

            long selectedShift = baseAssignment == null
                    ? 0L : baseAssignment.idhorarios;
            boolean hasBreak;
            String breakStart;
            String breakEnd;
            if (selectedShift == 0L) {
                boolean hasSavedBreak = baseAssignment != null
                        && baseAssignment.receso != null;
                hasBreak = hasSavedBreak
                        ? Boolean.TRUE.equals(baseAssignment.receso)
                        : attentionBase != null
                                && Boolean.TRUE.equals(attentionBase.recesobase);
                breakStart = hasSavedBreak
                        ? baseAssignment.horarioinicioreceso
                        : attentionBase == null ? null : attentionBase.inicioreceso;
                breakEnd = hasSavedBreak
                        ? baseAssignment.horafinreceso
                        : attentionBase == null ? null : attentionBase.finreceso;
            } else {
                hasBreak = baseAssignment != null
                        && Boolean.TRUE.equals(baseAssignment.receso);
                breakStart = baseAssignment == null
                        ? null : baseAssignment.horarioinicioreceso;
                breakEnd = baseAssignment == null
                        ? null : baseAssignment.horafinreceso;
            }
            boolean selectedBreak = hasBreak;
            String selectedBreakStart = breakStart;
            String selectedBreakEnd = breakEnd;
            host.runOnUiThread(() -> showTurnBaseEditor(
                    "Turno Base", selectedShift, selectedBreak,
                    selectedBreakStart, selectedBreakEnd,
                    this::saveBarberBaseAssignment));
        });
    }

    private void saveBarberBaseAssignment(
            long shiftId, boolean hasBreak, String breakStart, String breakEnd) {
        TurnoBaseBarbero assignment = baseAssignment == null
                ? new TurnoBaseBarbero() : baseAssignment;
        assignment.idbarbero = barberId;
        assignment.idhorarios = shiftId;
        assignment.receso = hasBreak;
        assignment.horarioinicioreceso = hasBreak ? breakStart : null;
        assignment.horafinreceso = hasBreak ? breakEnd : null;
        boolean editing = assignment.idturno_barbero > 0L;
        apiClient.saveBarberBaseTurn(SessionManager.getToken(host), assignment,
                editing, new AuthApiClient.BarberBaseTurnCallback() {
                    @Override
                    public void onSuccess(TurnoBaseBarbero saved) {
                        executor.execute(() -> {
                            database.turnoBaseBarberoDAO().insertar(saved);
                            baseAssignment = saved;
                            assignmentsByShiftId.clear();
                            if (saved.idhorarios > 0L) {
                                assignmentsByShiftId.put(saved.idhorarios, saved);
                            }
                            List<ShiftTemplate> templates = resolveTemplates(
                                    java.util.Collections.singletonList(saved));
                            host.runOnUiThread(() -> {
                                updateHeader(templates);
                                Toast.makeText(host,
                                        "El turno base se aplicará a la próxima semana.",
                                        Toast.LENGTH_LONG).show();
                            });
                        });
                    }

                    @Override
                    public void onError(String message) {
                        host.runOnUiThread(() ->
                                Toast.makeText(host, message, Toast.LENGTH_LONG).show());
                    }
                });
    }

    private void showTurnBaseEditor(
            String title,
            long currentShiftId,
            boolean initialBreak,
            String initialBreakStart,
            String initialBreakEnd,
            ShiftEditorListener listener) {
        LinearLayout content = new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(20);
        content.setPadding(padding, dp(8), padding, 0);

        TextView titleView = new TextView(host);
        titleView.setText(title);
        titleView.setTextColor(android.graphics.Color.parseColor("#263248"));
        titleView.setTextSize(20);
        content.addView(titleView);
        addEditorDivider(content, dp(10), 0);

        TextView shiftLabel = new TextView(host);
        shiftLabel.setText("Horario");
        shiftLabel.setTextColor(android.graphics.Color.parseColor("#263248"));
        shiftLabel.setTextSize(14);
        shiftLabel.setPadding(0, dp(24), 0, dp(6));
        content.addView(shiftLabel);
        Spinner shiftSpinner = new Spinner(host);
        List<String> shiftLabels = new ArrayList<>();
        shiftLabels.add("Horario de atención base");
        for (TurnosBase shift : availableShifts) {
            shiftLabels.add(safe(shift.enunciadoturno, "Turno base") + " ("
                    + formatTimeRange(shift.inicio, shift.fin) + ")");
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(host,
                android.R.layout.simple_spinner_item, shiftLabels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        shiftSpinner.setAdapter(adapter);
        GradientDrawable spinnerBackground = new GradientDrawable();
        spinnerBackground.setColor(android.graphics.Color.WHITE);
        spinnerBackground.setCornerRadius(dp(8));
        spinnerBackground.setStroke(dp(1),
                android.graphics.Color.rgb(217, 217, 217));
        android.graphics.drawable.Drawable dropdownIcon =
                androidx.core.content.ContextCompat.getDrawable(
                        host, R.drawable.ic_expand_more);
        android.graphics.drawable.LayerDrawable spinnerDrawable =
                new android.graphics.drawable.LayerDrawable(
                        new android.graphics.drawable.Drawable[]{
                                spinnerBackground, dropdownIcon
                        });
        spinnerDrawable.setLayerGravity(1,
                android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);
        spinnerDrawable.setLayerInset(1, 0, 0, dp(8), 0);
        shiftSpinner.setBackground(spinnerDrawable);
        shiftSpinner.setPadding(dp(12), 0, dp(40), 0);
        content.addView(shiftSpinner, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));

        int selectedPosition = 0;
        for (int index = 0; index < availableShifts.size(); index++) {
            if (availableShifts.get(index).idturnosbase == currentShiftId) {
                selectedPosition = index + 1;
                break;
            }
        }
        shiftSpinner.setSelection(selectedPosition);
        final int initialSelectedPosition = selectedPosition;

        LinearLayout breakSection = new LinearLayout(host);
        breakSection.setOrientation(LinearLayout.VERTICAL);
        addEditorDivider(content, dp(16), dp(4));
        SwitchMaterial breakSwitch = new SwitchMaterial(host);
        breakSwitch.setText("Receso");
        breakSwitch.setTextSize(18);
        breakSwitch.setTextColor(android.graphics.Color.parseColor("#263248"));
        breakSwitch.setChecked(initialBreak);
        breakSwitch.setPadding(0, dp(6), 0, dp(2));
        breakSwitch.setThumbTintList(android.content.res.ColorStateList.valueOf(
                android.graphics.Color.WHITE));
        breakSwitch.setTrackTintList(new android.content.res.ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_checked},
                        new int[]{}
                },
                new int[]{
                        android.graphics.Color.parseColor("#287F8D"),
                        android.graphics.Color.parseColor("#B7BDC5")
                }));
        breakSection.addView(breakSwitch);

        LinearLayout breakFields = new LinearLayout(host);
        breakFields.setOrientation(LinearLayout.HORIZONTAL);
        TextView breakStartLabel = createBreakTimeLabel("Inicio");
        TextView breakEndLabel = createBreakTimeLabel("Fin");
        EditText breakStart = timeField(initialBreakStart);
        EditText breakEnd = timeField(initialBreakEnd);
        styleBreakTimeField(breakStart);
        styleBreakTimeField(breakEnd);
        LinearLayout breakStartColumn = new LinearLayout(host);
        breakStartColumn.setOrientation(LinearLayout.VERTICAL);
        breakStartColumn.addView(breakStartLabel);
        breakStartColumn.addView(breakStart);
        LinearLayout breakEndColumn = new LinearLayout(host);
        breakEndColumn.setOrientation(LinearLayout.VERTICAL);
        breakEndColumn.addView(breakEndLabel);
        breakEndColumn.addView(breakEnd);
        LinearLayout.LayoutParams halfWidth = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        halfWidth.setMargins(0, dp(2), dp(6), 0);
        breakFields.addView(breakStartColumn, halfWidth);
        LinearLayout.LayoutParams secondWidth = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        secondWidth.setMargins(dp(6), dp(2), 0, 0);
        breakFields.addView(breakEndColumn, secondWidth);
        breakSection.addView(breakFields);
        content.addView(breakSection);
        boolean breakAllowed = supportsBreakForShift(selectedPosition);
        breakSection.setVisibility(breakAllowed ? View.VISIBLE : View.GONE);
        if (!breakAllowed) {
            breakSwitch.setChecked(false);
        }
        breakFields.setVisibility(breakAllowed && breakSwitch.isChecked()
                ? View.VISIBLE : View.GONE);
        breakSwitch.setOnCheckedChangeListener((button, checked) ->
                breakFields.setVisibility(checked ? View.VISIBLE : View.GONE));
        shiftSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            private int previousPosition = initialSelectedPosition;

            @Override
            public void onItemSelected(
                    android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (position == previousPosition) {
                    return;
                }
                previousPosition = position;
                boolean canHaveBreak = supportsBreakForShift(position);
                breakSection.setVisibility(canHaveBreak ? View.VISIBLE : View.GONE);
                if (!canHaveBreak) {
                    breakSwitch.setChecked(false);
                    breakStart.setText("");
                    breakEnd.setText("");
                    return;
                }
                boolean configuredBreak;
                String configuredStart;
                String configuredEnd;
                if (position == 0) {
                    configuredBreak = attentionBase != null
                            && Boolean.TRUE.equals(attentionBase.recesobase);
                    configuredStart = attentionBase == null
                            ? null : attentionBase.inicioreceso;
                    configuredEnd = attentionBase == null
                            ? null : attentionBase.finreceso;
                } else {
                    TurnoBaseBarbero assignment = assignmentsByShiftId.get(
                            availableShifts.get(position - 1).idturnosbase);
                    configuredBreak = assignment != null
                            && Boolean.TRUE.equals(assignment.receso);
                    configuredStart = assignment == null
                            ? null : assignment.horarioinicioreceso;
                    configuredEnd = assignment == null
                            ? null : assignment.horafinreceso;
                }
                breakSwitch.setChecked(configuredBreak);
                breakStart.setText(toDisplayTime(configuredStart));
                breakEnd.setText(toDisplayTime(configuredEnd));
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        AlertDialog dialog = new MaterialAlertDialogBuilder(host)
                .setView(content)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Guardar", null)
                .create();
        dialog.setOnShowListener(ignored ->
                {
                    styleScheduleDialogButtons(dialog);
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                    boolean hasBreak = breakSwitch.isChecked();
                    String breakStartValue = parseTime(breakStart.getText().toString());
                    String breakEndValue = parseTime(breakEnd.getText().toString());
                    if (hasBreak && (breakStartValue == null || breakEndValue == null)) {
                        breakStart.setError("Ingresa ambos horarios del receso.");
                        return;
                    }
                    long shiftId = shiftSpinner.getSelectedItemPosition() == 0
                            ? 0L
                            : availableShifts.get(
                                    shiftSpinner.getSelectedItemPosition() - 1)
                                    .idturnosbase;
                    boolean saveBreak = supportsBreakForShift(
                            shiftSpinner.getSelectedItemPosition()) && hasBreak;
                    listener.onSave(shiftId, saveBreak,
                            saveBreak ? breakStartValue : null,
                            saveBreak ? breakEndValue : null);
                    dialog.dismiss();
                });
                });
        dialog.show();
    }

    private boolean supportsBreakForShift(int position) {
        if (position == 0) {
            return true;
        }
        if (position < 0 || position > availableShifts.size()) {
            return false;
        }
        String shiftName = normalize(availableShifts.get(position - 1).enunciadoturno);
        return shiftName.contains("completo");
    }

    private TextView createBreakTimeLabel(String text) {
        TextView label = new TextView(host);
        label.setText(text);
        label.setTextColor(android.graphics.Color.parseColor("#263248"));
        label.setTextSize(14);
        label.setPadding(0, dp(2), 0, dp(4));
        return label;
    }

    private void styleBreakTimeField(EditText field) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(android.graphics.Color.rgb(232, 234, 244));
        background.setCornerRadius(dp(8));
        background.setStroke(dp(1), android.graphics.Color.rgb(203, 208, 222));
        field.setBackground(background);
        field.setPadding(dp(14), 0, dp(10), 0);
        field.setTextColor(android.graphics.Color.rgb(160, 165, 180));
        field.setTextSize(14);
        field.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(42)));
    }

    private void addEditorDivider(LinearLayout parent, int topMargin, int bottomMargin) {
        View divider = new View(host);
        divider.setBackgroundColor(android.graphics.Color.rgb(221, 217, 223));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        params.setMargins(dp(6), topMargin, dp(6), bottomMargin);
        parent.addView(divider, params);
    }

    private void styleScheduleDialogButtons(AlertDialog dialog) {
        styleScheduleDialogButton(dialog.getButton(AlertDialog.BUTTON_NEGATIVE), "#C51B20");
        styleScheduleDialogButton(dialog.getButton(AlertDialog.BUTTON_POSITIVE), "#287F8D");
    }

    private void styleScheduleDialogButton(android.widget.Button button, String color) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(android.graphics.Color.parseColor(color));
        background.setCornerRadius(dp(12));
        button.setBackground(background);
        button.setBackgroundTintList(null);
        button.setTextColor(android.graphics.Color.WHITE);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setTypeface(button.getTypeface(), android.graphics.Typeface.BOLD);
        button.setMinWidth(dp(96));
        button.setPadding(dp(16), dp(8), dp(16), dp(8));
        button.setStateListAnimator(null);
        button.setElevation(0f);
        android.view.ViewGroup.LayoutParams layoutParams = button.getLayoutParams();
        if (layoutParams instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) layoutParams;
            params.height = dp(44);
            params.bottomMargin = dp(2);
            button.setLayoutParams(params);
        }
    }

    private EditText timeField(String value) {
        EditText field = new EditText(host);
        field.setSingleLine(true);
        field.setHint("Hora");
        field.setFocusable(false);
        field.setInputType(InputType.TYPE_NULL);
        field.setText(toDisplayTime(value));
        field.setOnClickListener(v -> showTimePicker(field));
        return field;
    }

    private void showTimePicker(EditText field) {
        Calendar now = Calendar.getInstance();
        int hour = now.get(Calendar.HOUR_OF_DAY);
        int minute = now.get(Calendar.MINUTE);
        String normalized = parseTime(field.getText().toString());
        if (normalized != null) {
            String[] parts = normalized.split(":");
            hour = Integer.parseInt(parts[0]);
            minute = Integer.parseInt(parts[1]);
        }
        new TimePickerDialog(host, (picker, selectedHour, selectedMinute) ->
                field.setText(formatTime(String.format(Locale.US, "%02d:%02d",
                        selectedHour, selectedMinute))), hour, minute, false).show();
    }

    private CronogramaBarbero copy(CronogramaBarbero source) {
        CronogramaBarbero copy = new CronogramaBarbero();
        copy.idcronogramabarbero = source.idcronogramabarbero;
        copy.fecha = source.fecha;
        copy.estado = source.estado;
        copy.receso = source.receso;
        copy.horainicioreceso = source.horainicioreceso;
        copy.horafinreceso = source.horafinreceso;
        copy.retirotemprano = source.retirotemprano;
        copy.horaretiro = source.horaretiro;
        copy.idbarbero = source.idbarbero;
        copy.idhorario = source.idhorario;
        return copy;
    }

    private boolean isClosed(LocalDate date, HorarioAtencionDiario daily,
            HorarioDiaBase weekly) {
        if (daily != null && daily.estado != null) {
            return !daily.estado;
        }
        return weekly != null && Boolean.FALSE.equals(weekly.estado);
    }

    private String dayName(DayOfWeek day) {
        switch (day) {
            case MONDAY: return "lunes";
            case TUESDAY: return "martes";
            case WEDNESDAY: return "miercoles";
            case THURSDAY: return "jueves";
            case FRIDAY: return "viernes";
            case SATURDAY: return "sabado";
            case SUNDAY: return "domingo";
            default: throw new IllegalArgumentException("Día inválido: " + day);
        }
    }

    private String dayInitial(DayOfWeek day) {
        return dayName(day).substring(0, 1).toUpperCase(Locale.ROOT);
    }

    private String normalize(String value) {
        return value == null ? "" : java.text.Normalizer.normalize(
                value.trim().toLowerCase(Locale.ROOT),
                java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    private String fullName(Persona person) {
        if (person == null) {
            return "";
        }
        String names = person.nombres == null ? "" : person.nombres.trim();
        String lastNames = person.apellidos == null ? "" : person.apellidos.trim();
        return (names + " " + lastNames).trim();
    }

    private String safe(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }

    private String formatTimeRange(String start, String end) {
        if (isMissingTime(start) || isMissingTime(end)) {
            return "Sin horario";
        }
        String formattedStart = formatTime(start);
        String formattedEnd = formatTime(end);
        return formattedStart.isEmpty() || formattedEnd.isEmpty()
                ? "Sin horario" : formattedStart + " - " + formattedEnd;
    }

    private String formatTime(String value) {
        if (isMissingTime(value)) {
            return "";
        }
        String time = value.trim();
        if (time.contains("T")) {
            time = time.substring(time.indexOf('T') + 1);
        }
        if (time.length() >= 5) {
            time = time.substring(0, 5);
        }
        java.time.LocalTime parsed;
        try {
            parsed = java.time.LocalTime.parse(time);
        } catch (java.time.format.DateTimeParseException exception) {
            return "";
        }
        int hour = parsed.getHour();
        int minute = parsed.getMinute();
        String suffix = hour >= 12 ? "p.m." : "a.m.";
        int displayHour = hour % 12;
        if (displayHour == 0) {
            displayHour = 12;
        }
        return displayHour + ":" + String.format(Locale.US, "%02d", minute)
                + " " + suffix;
    }

    private String toDisplayTime(String value) {
        if (isMissingTime(value)) {
            return "";
        }
        return formatTime(value);
    }

    private boolean isMissingTime(String value) {
        return value == null || value.trim().isEmpty()
                || "null".equalsIgnoreCase(value.trim());
    }

    private String parseTime(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT)
                .replace("a.m.", "am").replace("p.m.", "pm");
        try {
            java.text.SimpleDateFormat parser = new java.text.SimpleDateFormat(
                    "h:mm a", Locale.US);
            parser.setLenient(false);
            java.util.Date parsed = parser.parse(normalized.toUpperCase(Locale.ROOT));
            return new java.text.SimpleDateFormat("HH:mm", Locale.US).format(parsed);
        } catch (Exception exception) {
            try {
                java.time.LocalTime time = java.time.LocalTime.parse(normalized);
                return time.format(DateTimeFormatter.ofPattern("HH:mm"));
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    private int dp(int value) {
        return Math.round(value * host.getResources().getDisplayMetrics().density);
    }

    private interface ShiftEditorListener {
        void onSave(long shiftId, boolean hasBreak, String breakStart, String breakEnd);
    }

    private static final class ShiftTemplate {
        private final long shiftId;
        private final boolean hasBreak;
        private final String breakStart;
        private final String breakEnd;

        private ShiftTemplate(long shiftId, boolean hasBreak,
                String breakStart, String breakEnd) {
            this.shiftId = shiftId;
            this.hasBreak = hasBreak;
            this.breakStart = breakStart;
            this.breakEnd = breakEnd;
        }
    }

    private static final class ScheduleDay {
        private final LocalDate date;
        private final boolean closed;
        private final List<CronogramaBarbero> schedules;

        private ScheduleDay(LocalDate date, boolean closed,
                List<CronogramaBarbero> schedules) {
            this.date = date;
            this.closed = closed;
            this.schedules = schedules;
        }
    }
}
