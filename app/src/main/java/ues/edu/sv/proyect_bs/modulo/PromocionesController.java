package ues.edu.sv.proyect_bs;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.gson.Gson;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ues.edu.sv.proyect_bs.data.AppDB;
import ues.edu.sv.proyect_bs.modelos.Promociones;
import ues.edu.sv.proyect_bs.modelos.TipoPromocion;

final class PromocionesController implements AdminViewController {
    private final MainActivity host;
    private final AppDB database;
    private final AuthApiClient apiClient = new AuthApiClient();
    private final SincronizacionLocal sincronizacionLocal;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Gson gson = new Gson();
    private final List<Promociones> rows = new ArrayList<>();
    private final Map<Long, String> typeNames = new HashMap<>();
    private String searchText = "";
    private int statusFilter;
    private boolean newestFirst = true;

    PromocionesController(MainActivity host) {
        this.host = host;
        database = AppDB.getInstance(host);
        sincronizacionLocal = new SincronizacionLocal(host);
    }

    @Override
    public void configure() {
        host.findViewById(R.id.toolbar_promotions).setOnClickListener(v ->
                host.showScreen(R.layout.pantalla_cortes_servicios));
        host.findViewById(R.id.promotion_status_filters).setVisibility(View.VISIBLE);
        host.configureSpinner(R.id.promotion_status_spinner, android.graphics.Color.WHITE,
                "Todas", "Activas", "Inactivas");
        ((android.widget.Spinner) host.findViewById(R.id.promotion_status_spinner))
                .setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                    @Override public void onItemSelected(AdapterView<?> parent, View view,
                                                       int position, long id) {
                        statusFilter = position;
                        render();
                    }
                    @Override public void onNothingSelected(AdapterView<?> parent) {}
                });
        host.configureSpinner(R.id.promotion_sort_spinner, android.graphics.Color.WHITE,
                "Más recientes", "Más antiguas");
        ((android.widget.Spinner) host.findViewById(R.id.promotion_sort_spinner))
                .setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                    @Override public void onItemSelected(AdapterView<?> parent, View view,
                                                       int position, long id) {
                        newestFirst = position == 0;
                        render();
                    }
                    @Override public void onNothingSelected(AdapterView<?> parent) {}
                });
        host.findViewById(R.id.action_add_promotion).setOnClickListener(v ->
                host.showPromotionForm());

        EditText search = findSearchInput();
        if (search != null) {
            search.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    searchText = s.toString().trim().toLowerCase(Locale.ROOT);
                    render();
                }
                @Override public void afterTextChanged(android.text.Editable s) {}
            });
        }
        loadPromotions();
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

    private void loadPromotions() {
        executor.execute(() -> {
            publishLocalData();
        });
        String token = SessionManager.getToken(host);
        if (token != null && !token.isEmpty()) {
            sincronizacionLocal.sincronizarPromociones(token, (ok, failed) ->
                    executor.execute(() -> {
                loadPromotionsFromApi();
                publishLocalData();
                    }));
        }
    }

    private void publishLocalData() {
        List<Promociones> loaded = database.promocionesDAO().obtenerTodos();
        List<TipoPromocion> loadedTypes = database.tipoPromocionDAO().obtenerTodos();
        final List<Promociones> loadedPromotions = loaded;
        final Map<Long, String> names = typeNames(loadedTypes);
        host.runOnUiThread(() -> {
            rows.clear();
            rows.addAll(loadedPromotions);
            typeNames.clear();
            typeNames.putAll(names);
            render();
        });
    }

    private void loadPromotionsFromApi() {
        try {
            java.util.Set<Long> pendingIds = new java.util.HashSet<>();
            for (ues.edu.sv.proyect_bs.modelos.OperacionPendiente operation
                    : database.operacionPendienteDAO()
                            .obtenerPendientesPorRecurso("promocion")) {
                if (operation.registroId != null && operation.registroId > 0L) {
                    pendingIds.add(operation.registroId);
                }
            }
            org.json.JSONArray promotions = apiClient.getAuthorizedArray(
                    "/promociones", SessionManager.getToken(host));
            for (int index = 0; index < promotions.length(); index++) {
                JSONObject item = promotions.optJSONObject(index);
                if (item == null) {
                    continue;
                }
                JSONObject type = item.optJSONObject("tipoPromocion");
                if (type == null) {
                    type = item.optJSONObject("tipo_promocion");
                }
                if (type != null && (!item.has("tipo")
                        || item.opt("tipo") instanceof JSONObject)) {
                    long typeId = type.has("idtipopromocion")
                            ? type.optLong("idtipopromocion")
                            : type.optLong("id");
                    if (typeId > 0L) {
                        item.put("tipo", typeId);
                    }
                }
                Promociones promotion = gson.fromJson(item.toString(), Promociones.class);
                if (promotion != null && promotion.idpromocion > 0L
                        && !pendingIds.contains(promotion.idpromocion)) {
                    database.promocionesDAO().insertar(promotion);
                }
            }

            org.json.JSONArray types = apiClient.getAuthorizedArray(
                    "/tipos-promocion", SessionManager.getToken(host));
            for (int index = 0; index < types.length(); index++) {
                JSONObject typeJson = types.optJSONObject(index);
                if (typeJson == null) {
                    continue;
                }
                TipoPromocion type = gson.fromJson(typeJson.toString(), TipoPromocion.class);
                if (type != null && type.idtipopromocion > 0L) {
                    database.tipoPromocionDAO().insertar(type);
                }
            }
        } catch (Exception exception) {
            android.util.Log.w("PromocionesController",
                    "No se pudieron cargar promociones desde la API", exception);
        }
    }

    private Map<Long, String> typeNames(List<TipoPromocion> types) {
        Map<Long, String> names = new HashMap<>();
        for (TipoPromocion type : types) {
            names.put(type.idtipopromocion, type.tipo);
        }
        return names;
    }

    private void render() {
        LinearLayout list = host.findViewById(R.id.promotion_list);
        if (list == null) {
            return;
        }
        list.removeAllViews();
        int visible = 0;
        int active = 0;
        List<Promociones> orderedRows = new ArrayList<>(rows);
        orderedRows.sort(this::compareCreationOrder);
        for (Promociones promotion : orderedRows) {
            if (Boolean.TRUE.equals(promotion.estado)) {
                active++;
            }
            if (!matches(promotion)) {
                continue;
            }
            View item = LayoutInflater.from(host).inflate(
                    R.layout.item_admin_promotion, list, false);
            list.addView(item);
            host.configurePromotionActions(item, promotion,
                    typeNames.get(promotion.tipo), typeNames);
            visible++;
        }
        TextView count = host.findViewById(R.id.promotion_active_count);
        if (count != null) {
            count.setText("Activas " + active + "/" + rows.size());
        }
    }

    private int compareCreationOrder(Promociones left, Promociones right) {
        boolean leftLocal = left.idpromocion <= 0L;
        boolean rightLocal = right.idpromocion <= 0L;
        int comparison;
        if (leftLocal != rightLocal) {
            comparison = leftLocal ? -1 : 1;
        } else if (leftLocal) {
            comparison = Long.compare(left.idpromocion, right.idpromocion);
        } else {
            comparison = Long.compare(right.idpromocion, left.idpromocion);
        }
        return newestFirst ? comparison : -comparison;
    }

    private boolean matches(Promociones promotion) {
        if (statusFilter == 1 && !Boolean.TRUE.equals(promotion.estado)) {
            return false;
        }
        if (statusFilter == 2 && Boolean.TRUE.equals(promotion.estado)) {
            return false;
        }
        if (!searchText.isEmpty()) {
            String title = promotion.descripcion == null ? "" : promotion.descripcion;
            String value = promotion.producto_descuento == null
                    ? "" : promotion.producto_descuento;
            String type = typeNames.get(promotion.tipo);
            return (title + " " + value + " " + (type == null ? "" : type))
                    .toLowerCase(Locale.ROOT).contains(searchText);
        }
        return true;
    }
}
