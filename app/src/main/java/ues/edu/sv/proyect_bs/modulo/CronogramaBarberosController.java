package ues.edu.sv.proyect_bs;

import android.graphics.Color;
import android.text.TextWatcher;
import android.text.Editable;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ues.edu.sv.proyect_bs.data.AppDB;
import ues.edu.sv.proyect_bs.modelos.Barberos;
import ues.edu.sv.proyect_bs.modelos.HorarioAtencionBase;
import ues.edu.sv.proyect_bs.modelos.Persona;
import ues.edu.sv.proyect_bs.modelos.TurnoBaseBarbero;
import ues.edu.sv.proyect_bs.modelos.TurnosBase;

final class CronogramaBarberosController implements AdminViewController {
    private final MainActivity host;
    private final AppDB database;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<ScheduleRow> rows = new ArrayList<>();
    private String searchText = "";
    private int statusFilter;

    CronogramaBarberosController(MainActivity host) {
        this.host = host;
        database = AppDB.getInstance(host);
    }

    @Override
    public void configure() {
        host.findViewById(R.id.toolbar_schedule).setOnClickListener(v ->
                host.showScreen(R.layout.pantalla_personal_turnos));
        host.configureSpinner(R.id.schedule_status_spinner, Color.DKGRAY,
                "Todos", "Activos", "Inactivos");
        ((android.widget.Spinner) host.findViewById(R.id.schedule_status_spinner))
                .setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(AdapterView<?> parent, View view,
                            int position, long id) {
                        statusFilter = position;
                        render();
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> parent) {
                    }
                });
        EditText search = findSearchInput();
        if (search != null) {
            search.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence value, int start, int count,
                        int after) {
                }

                @Override
                public void onTextChanged(CharSequence value, int start, int before,
                        int count) {
                    searchText = value.toString().trim().toLowerCase(Locale.ROOT);
                    render();
                }

                @Override
                public void afterTextChanged(Editable value) {
                }
            });
        }
        loadBarbers();
    }

    private EditText findSearchInput() {
        return findEditText(host.findViewById(R.id.admin_search_field));
    }

    private EditText findEditText(View view) {
        if (view instanceof EditText) {
            return (EditText) view;
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                EditText result = findEditText(group.getChildAt(index));
                if (result != null) {
                    return result;
                }
            }
        }
        return null;
    }

    private void loadBarbers() {
        executor.execute(() -> {
            List<Barberos> barbers = database.barberosDAO().obtenerTodos();
            List<TurnoBaseBarbero> assignments =
                    database.turnoBaseBarberoDAO().obtenerTodos();
            Map<Long, List<TurnoBaseBarbero>> assignmentsByBarber = new HashMap<>();
            for (TurnoBaseBarbero assignment : assignments) {
                assignmentsByBarber.computeIfAbsent(assignment.idbarbero,
                        ignored -> new ArrayList<>()).add(assignment);
            }
            HorarioAtencionBase defaultHours = database.horarioAtencionBaseDAO()
                    .obtenerTodos().stream().findFirst().orElse(null);
            List<ScheduleRow> loaded = new ArrayList<>();
            for (Barberos barber : barbers) {
                Persona person = barber.idpersona == null
                        ? null : database.personaDAO().obtenerPorId(barber.idpersona);
                List<TurnoBaseBarbero> barberAssignments =
                        assignmentsByBarber.getOrDefault(barber.idbarberos,
                                new ArrayList<>());
                List<TurnosBase> shifts = new ArrayList<>();
                boolean useDefaultHours = barberAssignments.isEmpty();
                for (TurnoBaseBarbero assignment : barberAssignments) {
                    if (assignment.idhorarios <= 0L) {
                        useDefaultHours = true;
                        continue;
                    }
                    TurnosBase shift = database.turnosBaseDAO()
                            .obtenerPorId(assignment.idhorarios);
                    if (shift == null) {
                        useDefaultHours = true;
                    } else {
                        shifts.add(shift);
                    }
                }
                loaded.add(new ScheduleRow(barber, person, shifts,
                        useDefaultHours ? defaultHours : null));
            }
            loaded.sort(Comparator.comparing(row -> row.fullName.toLowerCase(Locale.ROOT)));
            host.runOnUiThread(() -> {
                rows.clear();
                rows.addAll(loaded);
                render();
            });
        });
    }

    private void render() {
        LinearLayout list = host.findViewById(R.id.schedule_barbers_list);
        TextView activeCount = host.findViewById(R.id.schedule_active_count);
        int active = 0;
        for (ScheduleRow row : rows) {
            if (Boolean.TRUE.equals(row.barber.estado)) {
                active++;
            }
        }
        activeCount.setText("Activos  " + active + "/" + rows.size());
        list.removeAllViews();
        int visible = 0;
        for (ScheduleRow row : rows) {
            if (!matches(row)) {
                continue;
            }
            View item = LayoutInflater.from(host).inflate(
                    R.layout.item_admin_schedule_barber, list, false);
            TextView avatar = item.findViewById(R.id.disabled_schedule_avatar);
            TextView name = item.findViewById(R.id.schedule_barber_name);
            TextView shift = item.findViewById(R.id.schedule_barber_shift);
            TextView hours = item.findViewById(R.id.schedule_barber_hours);
            String[] nameParts = row.fullName.split("\\s+");
            avatar.setText(initials(nameParts));
            name.setText(row.fullName.isEmpty() ? "Sin nombre" : row.fullName);
            shift.setText(row.shiftNames());
            hours.setText(row.hoursText());
            if (!Boolean.TRUE.equals(row.barber.estado)) {
                host.setDisabledCard(item, -1);
            }
            host.applyDarkModeToView(item);
            item.setOnClickListener(v ->
                    host.showBarberSchedule(row.barber.idbarberos));
            list.addView(item);
            visible++;
        }
        if (visible == 0) {
            TextView empty = new TextView(host);
            empty.setText(rows.isEmpty()
                    ? "No hay barberos registrados"
                    : "No se encontraron barberos");
            empty.setTextColor(Color.DKGRAY);
            empty.setTextSize(16f);
            empty.setPadding(12, 24, 12, 24);
            list.addView(empty);
        }
    }

    private boolean matches(ScheduleRow row) {
        boolean active = Boolean.TRUE.equals(row.barber.estado);
        if (statusFilter == 1 && !active || statusFilter == 2 && active) {
            return false;
        }
        return searchText.isEmpty()
                || row.fullName.toLowerCase(Locale.ROOT).contains(searchText);
    }

    private String initials(String[] nameParts) {
        StringBuilder initials = new StringBuilder();
        for (String part : nameParts) {
            if (!part.isEmpty() && initials.length() < 2) {
                initials.append(Character.toUpperCase(part.charAt(0)));
            }
        }
        return initials.length() == 0 ? "?" : initials.toString();
    }

    private static final class ScheduleRow {
        private final Barberos barber;
        private final String fullName;
        private final List<TurnosBase> shifts;
        private final HorarioAtencionBase defaultHours;

        private ScheduleRow(Barberos barber, Persona person, List<TurnosBase> shifts,
                HorarioAtencionBase defaultHours) {
            this.barber = barber;
            String names = person == null || person.nombres == null
                    ? "" : person.nombres.trim();
            String lastNames = person == null || person.apellidos == null
                    ? "" : person.apellidos.trim();
            fullName = (names + " " + lastNames).trim();
            this.shifts = shifts;
            this.defaultHours = defaultHours;
        }

        private String shiftNames() {
            List<String> names = new ArrayList<>();
            for (TurnosBase shift : shifts) {
                names.add(shift.enunciadoturno == null || shift.enunciadoturno.isBlank()
                        ? "Turno base" : shift.enunciadoturno);
            }
            if (defaultHours != null || names.isEmpty()) {
                names.add("Horario de atención base");
            }
            return android.text.TextUtils.join("\n", names);
        }

        private String hoursText() {
            List<String> ranges = new ArrayList<>();
            for (TurnosBase shift : shifts) {
                ranges.add(formatTimeRange(shift.inicio, shift.fin));
            }
            if (defaultHours != null || ranges.isEmpty()) {
                ranges.add(formatTimeRange(
                        defaultHours == null ? null : defaultHours.apertura,
                        defaultHours == null ? null : defaultHours.cierre));
            }
            return android.text.TextUtils.join("\n", ranges);
        }

        private String formatTimeRange(String start, String end) {
            if (start == null || start.isEmpty() || end == null || end.isEmpty()) {
                return "Sin horario configurado";
            }
            return formatTime(start) + " - " + formatTime(end);
        }

        private String formatTime(String value) {
            String time = value.contains("T")
                    ? value.substring(value.indexOf('T') + 1) : value;
            String[] parts = time.split(":");
            int hour = Integer.parseInt(parts[0]);
            int minute = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            String suffix = hour >= 12 ? "p.m." : "a.m.";
            int displayHour = hour % 12;
            if (displayHour == 0) {
                displayHour = 12;
            }
            return displayHour + ":" + String.format(Locale.US, "%02d", minute)
                    + " " + suffix;
        }
    }
}
